// Có thể là địa chỉ đầy đủ (http://localhost:5000/api khi chạy npm run dev) hoặc đường dẫn tương đối
// (/api khi chạy trong Docker: nginx của web chuyển /api sang backend, nên web không cần biết cổng của backend).
export const API_URL: string =
  import.meta.env.VITE_API_URL || "http://localhost:5000/api";

// Chế độ demo (task 2.8): đăng nhập giả theo vai trò để xem giao diện khi backend 2.5 chưa xong.
// Bật bằng VITE_DEMO_AUTH=true trong web/.env. Khi nộp bản thật thì đặt false hoặc xóa dòng này.
export const IS_DEMO_AUTH: boolean = import.meta.env.VITE_DEMO_AUTH === "true";

/** Địa chỉ WebSocket suy ra từ API_URL: http→ws, https→wss; đường dẫn tương đối thì theo địa chỉ trang đang mở. */
function wsFromApi(api: string): string {
  const url = new URL(api, window.location.href);
  url.protocol = url.protocol === "https:" ? "wss:" : "ws:";
  return `${url.toString().replace(/\/$/, "")}/ws`;
}

// WebSocket/STOMP (task 4.3): ví dụ http://localhost:5000/api → ws://localhost:5000/api/ws, /api → ws://<trang>/api/ws
export const WS_URL: string = import.meta.env.VITE_WS_URL || wsFromApi(API_URL);
