import maplibregl, { type GeoJSONSource } from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import { useEffect, useRef, useState } from "react";
import { airspaceService, toFeatureCollection, type WardAt } from "../../lib/airspaceService";
import { MAP_MAX_BOUNDS, MAP_MIN_ZOOM, MAP_STYLE } from "../../lib/mapConfig";

interface Props {
  latitude: number | null;
  longitude: number | null;
  disabled?: boolean;
  onPick: (latitude: number, longitude: number) => void;
}

const HCM_CENTER: [number, number] = [106.7, 10.8];

/** Chọn vị trí trạm bằng cách bấm lên bản đồ; vùng cấm bay tô đỏ và báo tên phường của điểm đã chọn. */
export default function StationLocationPicker({ latitude, longitude, disabled, onPick }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const marker = useRef<maplibregl.Marker | null>(null);
  const pick = useRef({ onPick, disabled });
  pick.current = { onPick, disabled };
  const [ward, setWard] = useState<WardAt | null>(null);
  const has = latitude !== null && longitude !== null && !(latitude === 0 && longitude === 0);

  useEffect(() => {
    if (!box.current) return;
    const map = new maplibregl.Map({
      container: box.current,
      style: MAP_STYLE,
      center: has ? [longitude!, latitude!] : HCM_CENTER,
      zoom: has ? 13 : 10.3,
      maxBounds: MAP_MAX_BOUNDS,
      minZoom: MAP_MIN_ZOOM,
      attributionControl: { compact: true },
      dragRotate: false,
      pitchWithRotate: false,
    });
    mapRef.current = map;
    map.touchZoomRotate.disableRotation();
    map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");
    map.getCanvas().style.cursor = "crosshair";
    map.on("click", (e) => {
      if (!pick.current.disabled) pick.current.onPick(Number(e.lngLat.lat.toFixed(6)), Number(e.lngLat.lng.toFixed(6)));
    });
    map.on("load", () => {
      map.addSource("no-fly", { type: "geojson", data: toFeatureCollection([]) });
      map.addLayer({ id: "no-fly-fill", type: "fill", source: "no-fly", paint: { "fill-color": "#d92d20", "fill-opacity": 0.22 } });
      map.addLayer({ id: "no-fly-line", type: "line", source: "no-fly", paint: { "line-color": "#b42318", "line-width": 1 } });
      airspaceService
        .noFlyZones()
        .then((zones) => (map.getSource("no-fly") as GeoJSONSource | undefined)?.setData(toFeatureCollection(zones)))
        .catch(() => undefined);
    });
    return () => {
      marker.current = null;
      mapRef.current = null;
      map.remove();
    };
    // Bản đồ dựng một lần; điểm đã chọn cập nhật qua effect bên dưới.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    setWard(null);
    if (!map || !has) {
      marker.current?.remove();
      return;
    }
    marker.current ??= new maplibregl.Marker({ color: "#073b45" });
    marker.current.setLngLat([longitude!, latitude!]).addTo(map);
    if (!map.getBounds().contains([longitude!, latitude!])) map.easeTo({ center: [longitude!, latitude!] });
    let active = true;
    airspaceService
      .at(latitude!, longitude!)
      .then((w) => active && setWard(w))
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [latitude, longitude, has]);

  return (
    <div className="st-picker">
      <div ref={box} className="st-picker-map" role="region" aria-label="Bấm lên bản đồ để chọn vị trí trạm; vùng tô đỏ là vùng cấm bay" />
      <p className={ward?.noFly ? "ch-field-error" : "ch-muted"} role="status">
        {!has ? "Bấm lên bản đồ để chọn vị trí trạm. Vùng tô đỏ là vùng cấm bay."
          : `${latitude!.toFixed(6)}, ${longitude!.toFixed(6)}${ward ? ` · ${ward.name ?? "ngoài ranh giới đã biết"}` : ""}${ward?.noFly ? " — đang cấm bay, không đặt trạm ở đây được" : ""}`}
      </p>
    </div>
  );
}
