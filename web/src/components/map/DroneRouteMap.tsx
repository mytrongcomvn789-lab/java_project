import maplibregl, { type GeoJSONSource, type MapLayerMouseEvent } from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import { useEffect, useRef, useState } from "react";
import { airspaceService, toFeatureCollection } from "../../lib/airspaceService";
import { MAP_MAX_BOUNDS, MAP_MIN_ZOOM, MAP_STYLE } from "../../lib/mapConfig";
import "./droneRouteMap.css";

// Bản đồ một chuyến giao: hai trạm, tuyến bay và drone di chuyển theo thời gian.
// Vị trí drone là MÔ PHỎNG (backend chưa có GPS): tính theo giờ cất cánh / đến dự kiến của chuyến.
// Tuyến bay là danh sách điểm [kinh độ, vĩ độ]. Không truyền `route` thì bản đồ hỏi backend đường bay ngắn nhất
// né vùng cấm bay (GET /v1/airspace/route); chưa có kết quả hoặc lỗi thì tạm vẽ đường thẳng giữa hai trạm.

export interface MapStation {
  name: string | null;
  latitude: number | null;
  longitude: number | null;
}

type LngLat = [number, number];

interface Props {
  pickup: MapStation;
  dropoff: MapStation;
  /** Trạng thái đơn (OrderStatus) quyết định drone ở đâu và có đang bay không. */
  status: string;
  departureAt?: string | null;
  arrivalAt?: string | null;
  route?: LngLat[];
  /** Hiện tên trạm cạnh điểm trạm. */
  labels?: boolean;
  className?: string;
}

const has = (s: MapStation) =>
  s.latitude !== null && s.longitude !== null && !(s.latitude === 0 && s.longitude === 0);

/** Khoảng cách xấp xỉ (km) giữa hai điểm, đủ để chia tỉ lệ dọc tuyến. */
function km([lng1, lat1]: LngLat, [lng2, lat2]: LngLat): number {
  const r = Math.PI / 180;
  const h =
    Math.sin(((lat2 - lat1) * r) / 2) ** 2 +
    Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin(((lng2 - lng1) * r) / 2) ** 2;
  return 12742 * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** Điểm ở tỉ lệ f (0..1) dọc tuyến nhiều đoạn, kèm đoạn đang đi qua (để tính hướng bay). */
function along(route: LngLat[], f: number): { point: LngLat; from: LngLat; to: LngLat; done: LngLat[] } {
  const lengths = route.slice(1).map((p, i) => km(route[i], p));
  const total = lengths.reduce((a, b) => a + b, 0);
  let left = Math.max(0, Math.min(1, f)) * total;
  for (let i = 0; i < lengths.length; i++) {
    if (left <= lengths[i] || i === lengths.length - 1) {
      const t = lengths[i] === 0 ? 1 : Math.min(1, left / lengths[i]);
      const [a, b] = [route[i], route[i + 1]];
      const point: LngLat = [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
      return { point, from: a, to: b, done: [...route.slice(0, i + 1), point] };
    }
    left -= lengths[i];
  }
  return { point: route[0], from: route[0], to: route[1] ?? route[0], done: [route[0]] };
}

/** Drone ở đâu theo trạng thái đơn: tỉ lệ dọc tuyến, có đang bay không; null = chưa hiện drone. */
function progressAt(status: string, dep: number | null, arr: number | null, now: number) {
  if (status === "IN_TRANSIT") {
    if (dep !== null && arr !== null && arr > dep)
      return { f: (now - dep) / (arr - dep), flying: now < arr, estimated: false };
    return { f: 0.5, flying: true, estimated: true };
  }
  if (status === "PREPARING") return { f: 0, flying: false, estimated: false };
  if (status === "AWAITING_PICKUP" || status === "DELIVERED") return { f: 1, flying: false, estimated: false };
  return null;
}

// Icon drone kiểu huy hiệu: vòng tròn trắng viền teal, drone nét mảnh bên trong, mũi cam chỉ hướng bay.
// Vẽ trong hộp 60x60, mũi hướng lên; marker xoay theo hướng tuyến.
const DRONE_SVG = `
<svg viewBox="0 0 60 60" width="44" height="44" aria-hidden="true">
  <path class="nose" d="M30 0 L37 12 L23 12 Z"/>
  <circle class="badge" cx="30" cy="31" r="20"/>
  ${[[22, 23], [38, 23], [22, 39], [38, 39]]
    .map(([x, y]) => `<line class="arm" x1="30" y1="31" x2="${x}" y2="${y}"/>
  <g class="rotor"><circle class="ring" cx="${x}" cy="${y}" r="4.6"/><line class="blade" x1="${x - 4}" y1="${y}" x2="${x + 4}" y2="${y}"/></g>`)
    .join("")}
  <rect class="frame" x="26" y="26" width="8" height="10" rx="3"/>
</svg>`;

// Biểu tượng trong ghim trạm (nét theo lucide): gói hàng = trạm gửi, lá cờ = trạm nhận.
const STATION_ICON = {
  pickup:
    '<path d="m7.5 4.27 9 5.15"/><path d="M21 8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16Z"/><path d="m3.3 7 8.7 5 8.7-5"/><path d="M12 22V12"/>',
  dropoff: '<path d="M4 15s1-1 4-1 5 2 8 2 4-1 4-1V3s-1 1-4 1-5-2-8-2-4 1-4 1z"/><line x1="4" x2="4" y1="22" y2="15"/>',
};

/** Ghim trạm: mũi ghim nằm đúng tọa độ (anchor "bottom"), nhãn "Gửi"/"Nhận" (+ tên trạm) nằm cạnh đầu ghim. */
function stationEl(kind: "pickup" | "dropoff", name: string | null, labels: boolean) {
  const el = document.createElement("div");
  el.className = `drm-station ${kind}`;
  el.innerHTML = `<svg class="drm-pin" viewBox="0 0 36 46" width="28" height="36" aria-hidden="true">
    <path class="drm-pin-body" d="M18 45C18 45 3 29.5 3 18a15 15 0 0 1 30 0c0 11.5-15 27-15 27Z"/>
    <g transform="translate(9 9) scale(0.75)" fill="none" stroke="#fff" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">${STATION_ICON[kind]}</g>
  </svg>`;
  const tag = document.createElement("span");
  tag.className = "drm-tag";
  tag.textContent = kind === "pickup" ? "Gửi" : "Nhận";
  if (labels && name) {
    const label = document.createElement("small");
    label.textContent = name;
    tag.append(label);
  }
  el.append(tag);
  return el;
}

export default function DroneRouteMap({ pickup, dropoff, status, departureAt, arrivalAt, route, labels = true, className }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const ready = has(pickup) && has(dropoff);
  // Đường bay vòng tránh vùng cấm do backend tính (đồ thị tầm nhìn + Dijkstra).
  const [detour, setDetour] = useState<LngLat[] | null>(null);
  const [blocked, setBlocked] = useState("");
  const ends = ready ? [pickup.latitude!, pickup.longitude!, dropoff.latitude!, dropoff.longitude!] : null;
  const endsKey = JSON.stringify(ends);
  // Quản lý có thể bật/tắt vùng cấm khi bản đồ đang mở: hỏi lại mỗi 30 giây và khi người dùng quay lại tab.
  const [refresh, setRefresh] = useState(0);
  const showZones = useRef<() => void>(() => {});
  useEffect(() => {
    const bump = () => { if (!document.hidden) setRefresh((n) => n + 1); };
    const timer = window.setInterval(bump, 30_000);
    window.addEventListener("focus", bump);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("focus", bump);
    };
  }, []);
  useEffect(() => showZones.current(), [refresh]);
  // Đổi trạm: bỏ ngay đường cũ. Làm mới định kỳ thì giữ đường đang vẽ tới khi có kết quả mới.
  useEffect(() => {
    setDetour(null);
    setBlocked("");
  }, [endsKey, route]);
  useEffect(() => {
    if (!ends || (route && route.length >= 2)) return;
    let active = true;
    airspaceService
      .route(ends[0], ends[1], ends[2], ends[3])
      .then((r) => {
        if (!active) return;
        setBlocked(r.allowed ? "" : r.reason ?? "Không có đường bay hợp lệ");
        setDetour(r.allowed && r.waypoints.length >= 2 ? r.waypoints : null);
      })
      .catch(() => undefined); // lỗi thì giữ đường thẳng
    return () => {
      active = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [endsKey, route, refresh]);
  const path: LngLat[] | null = ready
    ? route && route.length >= 2
      ? route
      : detour ?? [[pickup.longitude!, pickup.latitude!], [dropoff.longitude!, dropoff.latitude!]]
    : null;
  const pathKey = JSON.stringify(path);
  // Giữ dữ liệu mới nhất trong ref: vòng lặp vẽ đọc từ đây, không phải dựng lại bản đồ khi trạng thái đổi.
  const live = useRef({ status, dep: departureAt ? Date.parse(departureAt) : null, arr: arrivalAt ? Date.parse(arrivalAt) : null });
  live.current = { status, dep: departureAt ? Date.parse(departureAt) : null, arr: arrivalAt ? Date.parse(arrivalAt) : null };

  useEffect(() => {
    if (!box.current || !path) return;
    const bounds = path.reduce((b, p) => b.extend(p), new maplibregl.LngLatBounds(path[0], path[0]));
    // Chừa phía trên cho các nhãn đè lên bản đồ (trạng thái, tuyến trạm) để không che ký hiệu trạm.
    const fit = { padding: { top: 150, bottom: 36, left: 72, right: 96 }, maxZoom: 15 }; // trên: nhãn đè + ghim + drone đậu
    const map = new maplibregl.Map({
      container: box.current,
      style: MAP_STYLE,
      maxBounds: MAP_MAX_BOUNDS, // chỉ trong TP.HCM
      minZoom: MAP_MIN_ZOOM,
      bounds,
      fitBoundsOptions: fit,
      attributionControl: { compact: true },
      dragRotate: false,
      pitchWithRotate: false,
    });
    // Khung đổi kích thước (vd giãn cho bằng khung bên cạnh): căn lại tuyến, trừ khi người dùng đã tự kéo / phóng to.
    let userMoved = false;
    map.on("dragstart", () => { userMoved = true; });
    map.on("zoomstart", (e) => { if ((e as { originalEvent?: unknown }).originalEvent) userMoved = true; });
    map.on("resize", () => { if (!userMoved) map.fitBounds(bounds, { ...fit, animate: false }); });
    map.scrollZoom.disable(); // bản đồ nằm trong trang: cuộn chuột để cuộn trang, phóng to bằng nút +/-
    map.touchZoomRotate.disableRotation();
    map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");

    const markers = [
      new maplibregl.Marker({ element: stationEl("pickup", pickup.name, labels), anchor: "bottom" }).setLngLat(path[0]).addTo(map),
      new maplibregl.Marker({ element: stationEl("dropoff", dropoff.name, labels), anchor: "bottom" }).setLngLat(path[path.length - 1]).addTo(map),
    ];
    const droneEl = document.createElement("div");
    droneEl.className = "drm-drone";
    droneEl.innerHTML = `<div class="drm-shadow">${DRONE_SVG}</div><div class="drm-body">${DRONE_SVG}</div>`;
    const drone = new maplibregl.Marker({ element: droneEl }).setLngLat(path[0]);

    let frame = 0;
    let lastLine = 0;
    let removed = false;
    map.on("load", () => {
      // Vùng cấm bay (phường/xã/đặc khu) tô đỏ nhạt dưới tuyến bay. Tải lỗi thì bỏ qua, bản đồ vẫn chạy.
      map.addSource("no-fly", { type: "geojson", data: toFeatureCollection([]) });
      map.addLayer({ id: "no-fly-fill", type: "fill", source: "no-fly", paint: { "fill-color": "#d92d20", "fill-opacity": 0.1 } });
      map.addLayer({ id: "no-fly-line", type: "line", source: "no-fly", paint: { "line-color": "#d92d20", "line-width": 1, "line-opacity": 0.45 } });
      showZones.current = () => {
        airspaceService.noFlyZones()
          .then((zones) => {
            if (!removed) (map.getSource("no-fly") as GeoJSONSource | undefined)?.setData(toFeatureCollection(zones));
          })
          .catch(() => undefined);
      };
      showZones.current();
      // Rê chuột hoặc chạm vào vùng đỏ: cho biết đang cấm phường nào (các phường sát nhau trông như một mảng).
      const tip = new maplibregl.Popup({ closeButton: false, closeOnClick: false });
      const showName = (e: MapLayerMouseEvent) => {
        const name = e.features?.[0]?.properties?.name;
        if (name) tip.setLngLat(e.lngLat).setText(`Cấm bay: ${name}`).addTo(map);
      };
      map.on("mousemove", "no-fly-fill", showName);
      map.on("click", "no-fly-fill", showName);
      map.on("mouseleave", "no-fly-fill", () => tip.remove());
      map.addSource("route", { type: "geojson", data: { type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: path } } });
      map.addSource("flown", { type: "geojson", data: { type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: [] } } });
      map.addLayer({ id: "route-casing", type: "line", source: "route", paint: { "line-color": "#ffffff", "line-width": 7, "line-opacity": 0.9 }, layout: { "line-cap": "round" } });
      map.addLayer({ id: "route", type: "line", source: "route", paint: { "line-color": "#073b45", "line-width": 3, "line-dasharray": [1.5, 1.5] }, layout: { "line-cap": "round" } });
      // Nền trắng dưới đoạn đã bay: khe giữa các nét cam không để lộ nét đứt màu tối của tuyến bên dưới.
      map.addLayer({ id: "flown-casing", type: "line", source: "flown", paint: { "line-color": "#ffffff", "line-width": 7 }, layout: { "line-cap": "round" } });
      map.addLayer({ id: "flown", type: "line", source: "flown", paint: { "line-color": "#f0893a", "line-width": 4, "line-dasharray": [2, 1.5] }, layout: { "line-cap": "round" } });

      const tick = (now: number) => {
        const { status: st, dep, arr } = live.current;
        const p = progressAt(st, dep, arr, Date.now());
        if (!p) {
          drone.remove();
        } else {
          const at = along(path, p.f);
          drone.setLngLat(at.point);
          if (!drone.getElement().isConnected) drone.addTo(map);
          // Hướng bay đo trên màn hình để mũi drone chỉ đúng hướng đường vẽ.
          const a = map.project(at.from), b = map.project(at.to);
          const angle = (Math.atan2(b.x - a.x, -(b.y - a.y)) * 180) / Math.PI;
          droneEl.classList.toggle("flying", p.flying);
          droneEl.classList.toggle("estimated", p.estimated);
          drone.setOffset(p.flying ? [0, 0] : [0, -58]); // đang đậu: lơ lửng ngay trên đầu ghim trạm, không che ghim
          droneEl.style.setProperty("--drm-angle", `${angle}deg`);
          if (now - lastLine > 400) {
            lastLine = now;
            (map.getSource("flown") as GeoJSONSource | undefined)?.setData({
              type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: p.f > 0 ? at.done : [] },
            });
          }
        }
        frame = requestAnimationFrame(tick);
      };
      frame = requestAnimationFrame(tick);
    });

    return () => {
      removed = true;
      showZones.current = () => {};
      cancelAnimationFrame(frame);
      markers.forEach((m) => m.remove());
      drone.remove();
      map.remove();
    };
    // Dựng lại bản đồ chỉ khi tuyến hoặc trạm đổi; trạng thái và giờ bay đi qua ref `live`.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pathKey, pickup.name, dropoff.name, labels]);

  if (!ready)
    return (
      <div className={`drm drm-empty ${className ?? ""}`} role="note">
        Chưa có tọa độ {!has(pickup) ? "trạm gửi" : ""}{!has(pickup) && !has(dropoff) ? " và " : ""}
        {!has(dropoff) ? "trạm nhận" : ""}: bản đồ hiện sau khi điều phối viên chốt trạm.
      </div>
    );
  return (
    <div className={`drm ${className ?? ""}`}>
      <div ref={box} className="drm-canvas" role="region" aria-label={`Bản đồ tuyến bay từ ${pickup.name ?? "trạm gửi"} đến ${dropoff.name ?? "trạm nhận"}`} />
      {blocked
        ? <span className="drm-sim drm-blocked" role="alert">Không bay được: {blocked}</span>
        : <span className="drm-sim">Vị trí drone mô phỏng · chưa có GPS thật</span>}
    </div>
  );
}
