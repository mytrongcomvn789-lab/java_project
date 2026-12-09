import maplibregl, { type GeoJSONSource } from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import { useEffect, useRef } from "react";
import { toFeatureCollection, type NoFlyZone } from "../../lib/airspaceService";
import { MAP_MAX_BOUNDS, MAP_MIN_ZOOM, MAP_STYLE } from "../../lib/mapConfig";

interface Props {
  boundaries: NoFlyZone[];
  noFly: Set<string>; // mã các phường đang cấm bay
  selected: string | null;
  onSelect: (code: string) => void;
  /** Đường bay thử (điểm [kinh độ, vĩ độ]) vẽ đè lên bản đồ; null = không vẽ. */
  route?: [number, number][] | null;
}

const HCM_CENTER: [number, number] = [106.70, 10.80];

/** Khung bao của một phường để bay tới khi chọn trong danh sách. */
function boundsOf(z: NoFlyZone) {
  const b = new maplibregl.LngLatBounds();
  z.polygons.forEach((poly) => poly[0]?.forEach((p) => b.extend(p)));
  return b;
}

/** Bản đồ ranh giới phường: phường cấm bay tô đỏ, phường đang chọn viền đậm; bấm vào phường để chọn. */
export default function AirspaceMap({ boundaries, noFly, selected, onSelect, route = null }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const loaded = useRef(false);
  const select = useRef(onSelect);
  select.current = onSelect;

  const data = () => toFeatureCollection(boundaries, (z) => ({ noFly: noFly.has(z.code) }));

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
    map.on("load", () => {
      map.addSource("wards", { type: "geojson", data: data(), promoteId: "code" });
      map.addLayer({
        id: "ward-fill", type: "fill", source: "wards",
        paint: {
          "fill-color": ["case", ["get", "noFly"], "#d92d20", "#087e8b"],
          "fill-opacity": ["case", ["get", "noFly"], 0.28, 0.04],
        },
      });
      map.addLayer({
        id: "ward-line", type: "line", source: "wards",
        paint: { "line-color": ["case", ["get", "noFly"], "#b42318", "#5b7a80"], "line-width": 0.8, "line-opacity": 0.7 },
      });
      map.addLayer({
        id: "ward-selected", type: "line", source: "wards", filter: ["==", ["get", "code"], ""],
        paint: { "line-color": "#073b45", "line-width": 3 },
      });
      map.addSource("trial", { type: "geojson", data: { type: "FeatureCollection", features: [] } });
      map.addLayer({ id: "trial-casing", type: "line", source: "trial", filter: ["==", ["geometry-type"], "LineString"],
        paint: { "line-color": "#ffffff", "line-width": 7 }, layout: { "line-cap": "round", "line-join": "round" } });
      map.addLayer({ id: "trial-line", type: "line", source: "trial", filter: ["==", ["geometry-type"], "LineString"],
        paint: { "line-color": "#f0893a", "line-width": 4, "line-dasharray": [2, 1.5] }, layout: { "line-cap": "round", "line-join": "round" } });
      map.addLayer({ id: "trial-points", type: "circle", source: "trial", filter: ["==", ["geometry-type"], "Point"],
        paint: { "circle-radius": 6, "circle-color": "#073b45", "circle-stroke-color": "#fff", "circle-stroke-width": 2 } });
      map.on("click", "ward-fill", (e) => {
        const code = e.features?.[0]?.properties?.code;
        if (typeof code === "string") select.current(code);
      });
      map.on("mouseenter", "ward-fill", () => { map.getCanvas().style.cursor = "pointer"; });
      map.on("mouseleave", "ward-fill", () => { map.getCanvas().style.cursor = ""; });
      loaded.current = true;
    });
    return () => {
      loaded.current = false;
      mapRef.current = null;
      map.remove();
    };
    // Bản đồ dựng một lần; dữ liệu và lựa chọn cập nhật qua các effect bên dưới.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Trạng thái cấm bay đổi: vẽ lại màu.
  useEffect(() => {
    const map = mapRef.current;
    const apply = () => (map?.getSource("wards") as GeoJSONSource | undefined)?.setData(data());
    if (loaded.current) apply();
    else map?.once("load", apply);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [boundaries, noFly]);

  // Chọn phường: viền đậm và bay tới phường đó.
  useEffect(() => {
    const map = mapRef.current;
    const apply = () => {
      map?.setFilter("ward-selected", ["==", ["get", "code"], selected ?? ""]);
      const z = boundaries.find((w) => w.code === selected);
      if (map && z) map.fitBounds(boundsOf(z), { padding: 60, maxZoom: 14, duration: 600 });
    };
    if (loaded.current) apply();
    else map?.once("load", apply);
  }, [selected, boundaries]);

  // Đường bay thử: vẽ đường + hai đầu, rồi căn bản đồ vừa đường.
  useEffect(() => {
    const map = mapRef.current;
    const apply = () => {
      const src = map?.getSource("trial") as GeoJSONSource | undefined;
      if (!map || !src) return;
      const pts = route ?? [];
      src.setData({
        type: "FeatureCollection",
        features: pts.length < 2 ? [] : [
          { type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: pts } },
          { type: "Feature", properties: {}, geometry: { type: "Point", coordinates: pts[0] } },
          { type: "Feature", properties: {}, geometry: { type: "Point", coordinates: pts[pts.length - 1] } },
        ],
      });
      if (pts.length >= 2) {
        const b = new maplibregl.LngLatBounds();
        pts.forEach((p) => b.extend(p));
        map.fitBounds(b, { padding: 70, maxZoom: 14, duration: 600 });
      }
    };
    if (loaded.current) apply();
    else map?.once("load", apply);
  }, [route]);

  return <div ref={box} className="as-map" role="region" aria-label="Bản đồ ranh giới phường, xã; vùng tô đỏ là vùng cấm bay" />;
}
