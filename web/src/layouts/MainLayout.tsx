import { ChevronDown, LogOut, Menu, X } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Link, NavLink, Outlet, useLocation, useNavigate } from "react-router-dom";
import NotificationBell from "../features/notifications/NotificationBell";
import Brand from "../components/ui/Brand";
import { useAuth } from "../features/auth/AuthContext";
import { getMenuForRole } from "../lib/navigation";
import { ROLES, ROLE_LABELS, ROLE_SHORT_LABELS } from "../lib/roles";

const initials = (name: string) =>
  name
    .split(" ")
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0]?.toUpperCase())
    .join("");

// Màu avatar "ngẫu nhiên" nhưng ổn định: cùng một người luôn ra cùng một màu.
const AVATAR_COLORS: [string, string][] = [
  ["#d9f3f0", "#075b57"],
  ["#d6e4f0", "#1f4f8a"],
  ["#ffeab8", "#7a4300"],
  ["#e6e0f5", "#4b3a8a"],
  ["#d4f1db", "#14602d"],
  ["#f5dce4", "#9a2f55"],
  ["#f2ecc8", "#7a6200"],
];
const avatarColor = (seed: string) => {
  let h = 0;
  for (const ch of seed) h = (h * 31 + ch.charCodeAt(0)) >>> 0;
  const [bg, fg] = AVATAR_COLORS[h % AVATAR_COLORS.length];
  return { background: bg, color: fg };
};

// Số mục hiện thẳng trên thanh menu; phần còn lại nằm trong "Thêm".
const INLINE_MAX = 5;

// Khung trang gồm: thanh trên cùng, header (logo + menu theo vai trò + tài khoản), thân trang, footer.
export default function MainLayout() {
  const { user, isDemo, demoLogin, logout } = useAuth();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [moreOpen, setMoreOpen] = useState(false);
  const moreRef = useRef<HTMLDivElement>(null);

  // Đổi trang thì đóng mọi menu đang mở.
  useEffect(() => {
    setMobileOpen(false);
    setMoreOpen(false);
  }, [pathname]);

  // Bấm ra ngoài thì đóng menu "Thêm".
  useEffect(() => {
    if (!moreOpen) return;
    const onClick = (e: MouseEvent) => {
      if (!moreRef.current?.contains(e.target as Node)) setMoreOpen(false);
    };
    document.addEventListener("mousedown", onClick);
    return () => document.removeEventListener("mousedown", onClick);
  }, [moreOpen]);

  if (!user) return null; // RequireAuth đã chặn, chỉ để thỏa kiểu TypeScript

  const menu = getMenuForRole(user.role);

  // Chỉ MỘT mục được sáng: mục khớp đường dẫn dài nhất (chính xác hoặc là trang con).
  // Vd /deliveries/new chỉ sáng "Tạo yêu cầu", còn /deliveries/123 sáng "Đơn giao hàng".
  const matches = (to: string) =>
    to === "/" ? pathname === "/" : pathname === to || pathname.startsWith(`${to}/`);
  const activeTo = menu
    .filter((i) => matches(i.to))
    .sort((a, b) => b.to.length - a.to.length)[0]?.to;

  const inline = menu.length > INLINE_MAX + 1 ? menu.slice(0, INLINE_MAX) : menu;
  const more = menu.slice(inline.length);
  const moreActive = more.some((i) => i.to === activeTo);

  const handleLogout = () => {
    logout();
    navigate("/login", { replace: true });
  };

  const renderLink = (i: (typeof menu)[number]) => (
    <NavLink
      key={`${i.to}-${i.label}`}
      to={i.to}
      end
      className={i.to === activeTo ? "active" : ""}
    >
      <i.icon size={17} strokeWidth={1.9} />
      {i.label}
    </NavLink>
  );

  return (
    <div className="site">
      <div className="topbar">
        <div className="topbar-inner">
          <div className="topbar-left">
            <span>SmartDrone Delivery · Giao hàng bằng drone từ trạm đến trạm</span>
          </div>
          <div className="topbar-right">
            {isDemo && <span className="demo-tag">DEMO</span>}
            {isDemo && (
              <div className="role-switch">
                {ROLES.map((r) => (
                  <button
                    key={r}
                    type="button"
                    className={user.role === r ? "on" : ""}
                    onClick={() => {
                      demoLogin(r);
                      navigate("/");
                    }}
                  >
                    {ROLE_SHORT_LABELS[r]}
                  </button>
                ))}
              </div>
            )}
            <span>
              <strong>{ROLE_LABELS[user.role]}</strong> · {user.email}
            </span>
          </div>
        </div>
      </div>

      <header className="site-header">
        <div className="site-header-inner">
          <Link to="/" aria-label="Về trang chủ">
            <Brand />
          </Link>

          <nav
            className={`main-nav ${mobileOpen ? "open" : ""}`}
            aria-label="Menu chính"
          >
            {inline.map(renderLink)}
            {more.length > 0 && (
              <div className="nav-more" ref={moreRef}>
                <button
                  type="button"
                  className={`nav-more-btn ${moreActive ? "active" : ""}`}
                  aria-expanded={moreOpen}
                  onClick={() => setMoreOpen((v) => !v)}
                >
                  Thêm <ChevronDown size={16} />
                </button>
                {(moreOpen || mobileOpen) && (
                  <div className="nav-more-menu">{more.map(renderLink)}</div>
                )}
              </div>
            )}
          </nav>

          <div className="header-actions">
            {user.role === "CUSTOMER" && !isDemo && (
              <NotificationBell userId={user.id} />
            )}
            <div className="user">
              <span className="avatar" style={avatarColor(user.id)}>
                {initials(user.fullName)}
              </span>
              <span className="user-name">{user.fullName}</span>
            </div>
            <button
              type="button"
              className="icon-btn"
              title="Đăng xuất"
              aria-label="Đăng xuất"
              onClick={handleLogout}
            >
              <LogOut size={18} />
            </button>
            <button
              type="button"
              className="icon-btn menu-toggle"
              aria-label={mobileOpen ? "Đóng menu" : "Mở menu"}
              aria-expanded={mobileOpen}
              onClick={() => setMobileOpen((v) => !v)}
            >
              {mobileOpen ? <X size={18} /> : <Menu size={18} />}
            </button>
          </div>
        </div>
      </header>

      <main className="site-body">
        <div className="container">
          <Outlet />
        </div>
      </main>

      <footer className="site-footer">
        <div className="footer-inner">
          <div className="footer-col">
            <Brand />
            <p className="footer-desc">
              Hệ thống giao hàng bằng drone kết nối từ trạm đến trạm. Từ yêu cầu giao hàng đến
              khoảnh khắc nhận kiện, mỗi bước đều rõ ràng và được theo dõi.
            </p>
          </div>
          <div className="footer-col">
            <h4>Chức năng</h4>
            <ul>
              {menu.slice(0, 6).map((i) => (
                <li key={`${i.to}-${i.label}`}>
                  <Link to={i.to}>{i.label}</Link>
                </li>
              ))}
            </ul>
          </div>
          <div className="footer-col">
            <h4>Tài khoản</h4>
            <ul>
              <li>
                <small>{user.fullName}</small>
                <br />
                <small>{user.email}</small>
              </li>
              <li>
                <Link to="/profile">Hồ sơ</Link>
              </li>
              <li>
                <button type="button" onClick={handleLogout}>
                  Đăng xuất
                </button>
              </li>
            </ul>
          </div>
        </div>
        <div className="footer-bottom">
          <div className="footer-bottom-inner">
            <span>© {new Date().getFullYear()} SmartDroneDelivery</span>
            <span>Đồ án SmartDroneDelivery</span>
          </div>
        </div>
      </footer>
    </div>
  );
}
