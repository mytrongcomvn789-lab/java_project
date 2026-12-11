import { Bell, CircleCheck, MapPin, Package, Send, TriangleAlert } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { realtime, type RealtimeState } from "../../lib/realtime";
import { useNotifications } from "../../lib/useNotifications";
import type { NotificationItem } from "../../lib/notificationService";
import "./notifications.css";

// Biểu tượng theo trạng thái đơn của thông báo; trạng thái khác dùng hình kiện hàng.
const STATUS_ICON: Record<string, typeof Package> = {
  IN_TRANSIT: Send,
  AWAITING_PICKUP: MapPin,
  DELIVERED: CircleCheck,
  FAILED: TriangleAlert,
  REJECTED: TriangleAlert,
};

const formatTime = (iso: string) =>
  new Date(iso).toLocaleString("vi-VN", {
    hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit", year: "numeric", hour12: false,
  });

export default function NotificationBell({ userId }: { userId: string }) {
  const { items, unreadCount, loading, error, reload, markRead, markAllRead } =
    useNotifications(userId);
  const [open, setOpen] = useState(false);
  const [link, setLink] = useState<RealtimeState>(realtime.getState());
  const box = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();

  useEffect(() => realtime.onState(setLink), []);

  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => {
      if (!box.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener("mousedown", close);
    return () => document.removeEventListener("mousedown", close);
  }, [open]);

  const openItem = (n: NotificationItem) => {
    setOpen(false);
    void markRead(n.id);
    navigate(`/deliveries/${n.orderId}`); // đúng đơn của thông báo
  };

  return (
    <div className="notif" ref={box}>
      <button
        type="button"
        className="icon-btn notif-btn"
        title="Thông báo"
        aria-label={`Thông báo${unreadCount ? `, ${unreadCount} chưa đọc` : ""}`}
        onClick={() => setOpen((v) => !v)}
      >
        <Bell size={21} strokeWidth={1.8} />
        {unreadCount > 0 && (
          <span className="notif-badge">
            {unreadCount > 99 ? "99+" : unreadCount}
          </span>
        )}
      </button>

      {open && (
        <div
          className="notif-panel"
          role="dialog"
          aria-label="Thông báo đơn hàng"
        >
          <div className="notif-head">
            <strong>Thông báo</strong>
            <button
              type="button"
              className="notif-link"
              disabled={unreadCount === 0}
              onClick={() => void markAllRead()}
            >
              Đánh dấu đã đọc tất cả
            </button>
          </div>
          {link === "reconnecting" && (
            <div className="notif-note">Đang kết nối lại…</div>
          )}
          {error && (
            <div className="notif-note">
              {error}{" "}
              <button
                type="button"
                className="notif-link"
                onClick={() => void reload()}
              >
                Thử lại
              </button>
            </div>
          )}
          {loading && items.length === 0 && (
            <div className="notif-note">Đang tải…</div>
          )}
          {!loading && !error && items.length === 0 && (
            <div className="notif-note">Chưa có thông báo nào.</div>
          )}
          <ul className="notif-list" data-lenis-prevent>
            {items.map((n) => {
              const Icon = n.type === "NO_FLY_ZONE" ? TriangleAlert : STATUS_ICON[n.status] ?? Package;
              return (
                <li key={n.id}>
                  <button
                    type="button"
                    className={`notif-item${n.readAt ? "" : " unread"}`}
                    onClick={() => openItem(n)}
                  >
                    <span className="notif-icon"><Icon size={18} aria-hidden="true" /></span>
                    <span className="notif-text">
                      <span className="notif-title">{n.title}</span>
                      <span className="notif-body">{n.body}</span>
                      <span className="notif-time">{formatTime(n.createdAt)}</span>
                    </span>
                    <span className="notif-dot" aria-hidden="true" />
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      )}
    </div>
  );
}
