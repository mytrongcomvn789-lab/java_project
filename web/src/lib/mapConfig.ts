import type { LngLatBoundsLike, StyleSpecification } from "maplibre-gl";

// Hệ thống chỉ phục vụ TP.HCM (từ 1/7/2025 gồm cả Bình Dương, Bà Rịa - Vũng Tàu và đặc khu Côn Đảo):
// khóa bản đồ trong khung này, không kéo hay thu nhỏ ra ngoài được. Khung bao các trạm phường (gồm Côn Đảo) cộng lề.
export const MAP_MAX_BOUNDS: LngLatBoundsLike = [
  [106.2, 8.45], // tây nam (gồm Côn Đảo)
  [107.75, 11.65], // đông bắc (gồm Bình Dương, Bà Rịa - Vũng Tàu)
];
export const MAP_MIN_ZOOM = 8;

// Nguồn bản đồ nền. Mặc định: ảnh bản đồ OpenStreetMap online (dùng lượng nhỏ, phải ghi nguồn).
// Đổi sang bản đồ khác (offline PMTiles trên MinIO, MapTiler...) bằng VITE_MAP_STYLE_URL trỏ tới file style JSON,
// không phải sửa component bản đồ.
const OSM_RASTER_STYLE: StyleSpecification = {
  version: 8,
  sources: {
    osm: {
      type: "raster",
      tiles: ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      tileSize: 256,
      maxzoom: 19,
      attribution:
        '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap</a>',
    },
  },
  layers: [{ id: "osm", type: "raster", source: "osm" }],
};

export const MAP_STYLE: string | StyleSpecification =
  import.meta.env.VITE_MAP_STYLE_URL || OSM_RASTER_STYLE;
