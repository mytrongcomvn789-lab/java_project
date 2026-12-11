import Lenis from "lenis";
import "lenis/dist/lenis.css";
import { useEffect } from "react";

// Cuộn mượt bằng con lăn / bàn di chuột cho cả trang. Vùng cuộn riêng (cửa sổ, khung thông báo, lịch sử chat)
// vẫn tự cuộn; bản đồ giữ con lăn để phóng to. Người bật "giảm chuyển động" trong hệ điều hành thì cuộn như thường.
export function useSmoothScroll() {
  useEffect(() => {
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const lenis = new Lenis({
      autoRaf: true,
      lerp: 0.12,
      allowNestedScroll: true,
      stopInertiaOnNavigate: true,
      prevent: (node) => node.classList.contains("maplibregl-map"),
    });
    return () => lenis.destroy();
  }, []);
}
