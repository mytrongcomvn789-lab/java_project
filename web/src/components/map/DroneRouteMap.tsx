import maplibregl, { type GeoJSONSource } from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import { useEffect, useRef } from "react";
import { MAP_MAX_BOUNDS, MAP_MIN_ZOOM, MAP_STYLE } from "../../lib/mapConfig";
import "./droneRouteMap.css";

// Bản đồ một chuyến giao: hai trạm, tuyến bay và drone di chuyển theo thời gian.
// Vị trí drone là MÔ PHỎNG (backend chưa có GPS): tính theo giờ cất cánh / đến dự kiến của chuyến.
// Tuyến bay là danh sách điểm [kinh độ, vĩ độ]; mặc định đường thẳng giữa hai trạm. Khi backend tính
// đường bay vòng tránh vùng cấm bay, chỉ cần truyền danh sách điểm đó vào `route`.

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

const DRONE_SVG = `
<svg viewBox="0 0 60 60" width="44" height="44" aria-hidden="true">
  ${[[15, 15], [45, 15], [15, 45], [45, 45]]
    .map(([x, y]) => `<line class="arm" x1="30" y1="30" x2="${x}" y2="${y}"/>
  <circle class="disc" cx="${x}" cy="${y}" r="9.5"/>
  <g class="rotor"><rect class="blade" x="${x - 9}" y="${y - 1.4}" width="18" height="2.8" rx="1.4"/><rect class="blade" x="${x - 1.4}" y="${y - 9}" width="2.8" height="18" rx="1.4"/></g>`)
    .join("")}
  <rect class="frame" x="23" y="21" width="14" height="18" rx="5"/>
  <path class="nose" d="M30 13 L35.5 22 L24.5 22 Z"/>
</svg>`;

function stationEl(kind: "pickup" | "dropoff", name: string | null, labels: boolean) {
  const el = document.createElement("div");
  el.className = `drm-station ${kind}`;
  const pad = document.createElement("span");
  pad.className = "drm-pad";
  pad.textContent = kind === "pickup" ? "Gửi" : "Nhận";
  el.append(pad);
  if (labels && name) {
    const label = document.createElement("span");
    label.className = "drm-label";
    label.textContent = name;
    el.append(label);
  }
  return el;
}

export default function DroneRouteMap({ pickup, dropoff, status, departureAt, arrivalAt, route, labels = true, className }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const ready = has(pickup) && has(dropoff);
  const path: LngLat[] | null = ready
    ? route && route.length >= 2
      ? route
      : [[pickup.longitude!, pickup.latitude!], [dropoff.longitude!, dropoff.latitude!]]
    : null;
  const pathKey = JSON.stringify(path);
  // Giữ dữ liệu mới nhất trong ref: vòng lặp vẽ đọc từ đây, không phải dựng lại bản đồ khi trạng thái đổi.
  const live = useRef({ status, dep: departureAt ? Date.parse(departureAt) : null, arr: arrivalAt ? Date.parse(arrivalAt) : null });
  live.current = { status, dep: departureAt ? Date.parse(departureAt) : null, arr: arrivalAt ? Date.parse(arrivalAt) : null };

  useEffect(() => {
    if (!box.current || !path) return;
    const bounds = path.reduce((b, p) => b.extend(p), new maplibregl.LngLatBounds(path[0], path[0]));
    // Chừa phía trên cho các nhãn đè lên bản đồ (trạng thái, tuyến trạm) để không che ký hiệu trạm.
    const fit = { padding: { top: 96, bottom: 48, left: 56, right: 56 }, maxZoom: 15 };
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
      new maplibregl.Marker({ element: stationEl("pickup", pickup.name, labels) }).setLngLat(path[0]).addTo(map),
      new maplibregl.Marker({ element: stationEl("dropoff", dropoff.name, labels) }).setLngLat(path[path.length - 1]).addTo(map),
    ];
    const droneEl = document.createElement("div");
    droneEl.className = "drm-drone";
    droneEl.innerHTML = `<div class="drm-shadow">${DRONE_SVG}</div><div class="drm-body">${DRONE_SVG}</div>`;
    const drone = new maplibregl.Marker({ element: droneEl }).setLngLat(path[0]);

    let frame = 0;
    let lastLine = 0;
    map.on("load", () => {
      map.addSource("route", { type: "geojson", data: { type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: path } } });
      map.addSource("flown", { type: "geojson", data: { type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: [] } } });
      map.addLayer({ id: "route-casing", type: "line", source: "route", paint: { "line-color": "#ffffff", "line-width": 7, "line-opacity": 0.9 }, layout: { "line-cap": "round" } });
      map.addLayer({ id: "route", type: "line", source: "route", paint: { "line-color": "#073b45", "line-width": 3, "line-dasharray": [1.5, 1.5] }, layout: { "line-cap": "round" } });
      map.addLayer({ id: "flown", type: "line", source: "flown", paint: { "line-color": "#f0893a", "line-width": 4.5 }, layout: { "line-cap": "round" } });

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
          drone.setOffset(p.flying ? [0, 0] : [24, -22]); // đang đậu: đứng cạnh trạm, không che ký hiệu trạm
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
      <span className="drm-sim">Vị trí drone mô phỏng · chưa có GPS thật</span>
    </div>
  );
}
