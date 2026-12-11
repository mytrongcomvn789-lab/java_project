import maplibregl, { type GeoJSONSource } from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import { useEffect, useRef } from "react";
import { toFeatureCollection, type NoFlyZone } from "../../lib/airspaceService";
import { MAP_MAX_BOUNDS, MAP_MIN_ZOOM, MAP_STYLE } from "../../lib/mapConfig";
import type { Station } from "../../lib/stationService";

type LngLat = [number, number];

/** Đường bay thử: đường thẳng giữa hai trạm, đường vòng (nếu có) và đường thẳng có cắt vùng cấm không. */
export interface TrialRoute {
  straight: [LngLat, LngLat];
  detour: LngLat[] | null;
  straightBlocked: boolean;
}

interface Props {
  boundaries: NoFlyZone[];
  noFly: Set<string>; // mã các phường đang cấm bay
  selected: string | null;
  onSelect: (code: string) => void;
  stations: Station[];
  buffer: LngLat[][]; // biên khoảng đệm 150 m quanh vùng cấm
  trial: TrialRoute | null;
}

const HCM_CENTER: LngLat = [106.70, 10.80];

const lines = (paths: LngLat[][]) => ({
  type: "FeatureCollection" as const,
  features: paths.map((coordinates) => ({
    type: "Feature" as const, properties: {}, geometry: { type: "LineString" as const, coordinates },
  })),
});

/** Khung bao của một phường để bay tới khi chọn trong danh sách. */
function boundsOf(z: NoFlyZone) {
  const b = new maplibregl.LngLatBounds();
  z.polygons.forEach((poly) => poly[0]?.forEach((p) => b.extend(p)));
  return b;
}

/** Số trạm nằm trong mỗi phường (kiểm tra điểm trong đa giác ngay trên trình duyệt). */
function inside([x, y]: LngLat, z: NoFlyZone) {
  return z.polygons.some((poly) => {
    let odd = false;
    poly.forEach((ring) => {
      for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
        const [xi, yi] = ring[i], [xj, yj] = ring[j];
        if (yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) odd = !odd;
      }
    });
    return odd;
  });
}

const spotOf = (s: Station): LngLat | null =>
  s.latitude || s.longitude ? [s.longitude!, s.latitude!] : null;

/** Bản đồ quản lý: phường cấm bay tô đỏ, khoảng đệm nét đứt, các trạm, đường bay thử; bấm vào phường để chọn. */
export default function AirspaceMap({ boundaries, noFly, selected, onSelect, stations, buffer, trial }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const loaded = useRef(false);
  const select = useRef(onSelect);
  select.current = onSelect;
  // Dữ liệu cho tooltip đọc qua ref vì sự kiện chuột chỉ gắn một lần.
  const info = useRef({ noFly, stations, boundaries });
  info.current = { noFly, stations, boundaries };

  const data = () => toFeatureCollection(boundaries, (z) => ({ noFly: noFly.has(z.code) }));
  /** Chạy ngay nếu bản đồ đã tải xong, không thì đợi sự kiện load. */
  const whenLoaded = (apply: (map: maplibregl.Map) => void) => {
    const map = mapRef.current;
    if (!map) return;
    if (loaded.current) apply(map);
    else map.once("load", () => apply(map));
  };

  useEffect(() => {
    if (!box.current) return;
    const map = new maplibregl.Map({
      container: box.current,
      style: MAP_STYLE,
      center: HCM_CENTER,
      zoom: 10.3,
      maxBounds: MAP_MAX_BOUNDS,
      minZoom: MAP_MIN_ZOOM,
      attributionControl: { compact: true },
      dragRotate: false,
      pitchWithRotate: false,
    });
    mapRef.current = map;
    map.touchZoomRotate.disableRotation();
    map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");
    const tip = new maplibregl.Popup({ closeButton: false, closeOnClick: false, className: "as-tip", offset: 12 });
    map.on("load", () => {
      loaded.current = true;
      map.addSource("wards", { type: "geojson", data: toFeatureCollection([]), promoteId: "code" });
      map.addLayer({
        id: "ward-fill", type: "fill", source: "wards",
        paint: {
          "fill-color": ["case", ["get", "noFly"], "#d92d20", "#087e8b"],
          "fill-opacity": ["case", ["get", "noFly"], 0.28, 0.05],
        },
      });
      map.addLayer({
        id: "ward-line", type: "line", source: "wards",
        paint: {
          "line-color": ["case", ["get", "noFly"], "#b42318", "#0b5c66"],
          "line-width": ["case", ["get", "noFly"], 1, 1.4],
          "line-opacity": 0.85,
        },
      });
      map.addLayer({
        id: "ward-selected", type: "line", source: "wards", filter: ["==", ["get", "code"], ""],
        paint: { "line-color": "#073b45", "line-width": 3 },
      });
      map.addSource("buffer", { type: "geojson", data: lines([]) });
      map.addLayer({ id: "buffer-line", type: "line", source: "buffer",
        paint: { "line-color": "#b42318", "line-width": 1.2, "line-dasharray": [3, 3] } });
      map.addSource("straight", { type: "geojson", data: lines([]) });
      map.addLayer({ id: "straight-line", type: "line", source: "straight",
        paint: { "line-color": "#d92d20", "line-width": 1.5 } });
      map.addSource("detour", { type: "geojson", data: lines([]) });
      map.addLayer({ id: "detour-casing", type: "line", source: "detour",
        paint: { "line-color": "#ffffff", "line-width": 7 }, layout: { "line-cap": "round", "line-join": "round" } });
      map.addLayer({ id: "detour-line", type: "line", source: "detour",
        paint: { "line-color": "#f0893a", "line-width": 4 }, layout: { "line-cap": "round", "line-join": "round" } });
      map.on("click", "ward-fill", (e) => {
        const code = e.features?.[0]?.properties?.code;
        if (typeof code === "string") select.current(code);
      });
      map.on("mousemove", "ward-fill", (e) => {
        const code = e.features?.[0]?.properties?.code;
        const { boundaries: all, noFly: banned, stations: list } = info.current;
        const ward = all.find((w) => w.code === code);
        if (!ward) return;
        map.getCanvas().style.cursor = "pointer";
        const count = list.filter((s) => { const at = spotOf(s); return at && inside(at, ward); }).length;
        const el = document.createElement("div");
        const name = document.createElement("strong");
        name.textContent = ward.name;
        const state = document.createElement("div");
        state.textContent = `${banned.has(ward.code) ? "Đang cấm bay" : "Cho phép bay"} · ${count} trạm`;
        el.append(name, state);
        tip.setLngLat(e.lngLat).setDOMContent(el).addTo(map);
      });
      map.on("mouseleave", "ward-fill", () => { map.getCanvas().style.cursor = ""; tip.remove(); });
    });
    return () => {
      loaded.current = false;
      mapRef.current = null;
      map.remove();
    };
  }, []);

  // Ranh giới và trạng thái cấm bay đổi: vẽ lại màu.
  useEffect(() => {
    whenLoaded((map) => (map.getSource("wards") as GeoJSONSource | undefined)?.setData(data()));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [boundaries, noFly]);

  useEffect(() => {
    whenLoaded((map) => (map.getSource("buffer") as GeoJSONSource | undefined)?.setData(lines(buffer)));
  }, [buffer]);

  // Trạm là marker HTML (nền bản đồ ảnh không có phông chữ cho lớp ký hiệu).
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    const markers = stations.flatMap((s) => {
      const at = spotOf(s);
      if (!at) return [];
      const el = document.createElement("div");
      el.className = `as-station${s.inNoFlyZone ? " grounded" : ""}`;
      el.textContent = s.inNoFlyZone ? "✕" : "";
      el.title = s.inNoFlyZone ? `${s.name} · trong vùng cấm bay ${s.noFlyWard ?? ""}` : s.name;
      return [new maplibregl.Marker({ element: el }).setLngLat(at).addTo(map)];
    });
    return () => markers.forEach((m) => m.remove());
  }, [stations]);

  // Chọn phường: viền đậm và bay tới phường đó.
  useEffect(() => {
    whenLoaded((map) => {
      map.setFilter("ward-selected", ["==", ["get", "code"], selected ?? ""]);
      const z = boundaries.find((w) => w.code === selected);
      if (z) map.fitBounds(boundsOf(z), { padding: 60, maxZoom: 14, duration: 600 });
    });
  }, [selected, boundaries]);

  // Đường bay thử: đường thẳng đỏ mảnh (ghi "bị chặn" nếu cắt vùng cấm) và đường vòng màu cam.
  useEffect(() => {
    let label: maplibregl.Marker | null = null;
    whenLoaded((map) => {
      (map.getSource("straight") as GeoJSONSource | undefined)?.setData(lines(trial ? [trial.straight] : []));
      (map.getSource("detour") as GeoJSONSource | undefined)?.setData(lines(trial?.detour ? [trial.detour] : []));
      if (!trial) return;
      const [a, b] = trial.straight;
      if (trial.straightBlocked) {
        const el = document.createElement("span");
        el.className = "as-blocked";
        el.textContent = "bị chặn";
        label = new maplibregl.Marker({ element: el }).setLngLat([(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]).addTo(map);
      }
      const bounds = new maplibregl.LngLatBounds();
      [...trial.straight, ...(trial.detour ?? [])].forEach((p) => bounds.extend(p));
      map.fitBounds(bounds, { padding: 70, maxZoom: 14, duration: 600 });
    });
    return () => { label?.remove(); };
  }, [trial]);

  return <div ref={box} className="as-map" role="region" aria-label="Bản đồ ranh giới phường, xã; vùng tô đỏ là vùng cấm bay" />;
}
