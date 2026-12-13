import { ChevronDown, LogOut, Menu, Phone, Smartphone, X } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Link, NavLink, Outlet, useLocation, useNavigate } from "react-router-dom";
import NotificationBell from "../features/notifications/NotificationBell";
import Brand from "../components/ui/Brand";
import { useAuth } from "../features/auth/AuthContext";
import { NAV_BADGE_PATHS, getMenuForRole, getNavEntries } from "../lib/navigation";
import { orderService } from "../lib/orderService";
import { receiptService } from "../lib/receiptService";
import { ROLES, ROLE_LABELS, ROLE_SHORT_LABELS } from "../lib/roles";
import { useSmoothScroll } from "../lib/useSmoothScroll";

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

// Logo Facebook (hình theo Simple Icons, giấy phép CC0); lucide-react không còn icon thương hiệu.
function FacebookLogo() {
  return (
    <svg width="24" height="24" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
      <path d="M9.101 23.691v-7.98H6.627v-3.667h2.474v-1.58c0-4.085 1.848-5.978 5.858-5.978.401 0 .955.042 1.468.103a8.68 8.68 0 0 1 1.141.195v3.325a8.623 8.623 0 0 0-.653-.036 26.805 26.805 0 0 0-.733-.009c-.707 0-1.259.096-1.675.309a1.686 1.686 0 0 0-.679.622c-.258.42-.374.995-.374 1.752v1.297h3.919l-.386 2.103-.287 1.564h-3.246v8.245C19.396 23.238 24 18.179 24 12.044c0-6.627-5.373-12-12-12s-12 5.373-12 12c0 5.628 3.874 10.35 9.101 11.647Z" />
    </svg>
  );
}

// Khung trang gồm: thanh đổi vai trò (chỉ chế độ demo), header màu xanh đậm (logo + menu theo vai trò + tài khoản), thân trang, footer.
export default function MainLayout() {
  const { user, isDemo, demoLogin, logout } = useAuth();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [openGroup, setOpenGroup] = useState<string | null>(null);
  const navRef = useRef<HTMLElement>(null);
  const pageRef = useRef<HTMLDivElement>(null);
  useSmoothScroll();
  const [badge, setBadge] = useState<number | null>(null);

  // Đổi trang thì đóng mọi menu đang mở và cuộn về đầu trang (kể cả khi bấm từ footer).
  useEffect(() => {
    setMobileOpen(false);
    setOpenGroup(null);
    window.scrollTo({ top: 0, left: 0, behavior: "instant" });
    // Trang mới trượt nhẹ vào. Dùng Web Animations để không gắn lại trang và không để lại transform
    // (transform còn lại sẽ làm lệch các cửa sổ position: fixed bên trong).
    if (!window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      pageRef.current?.animate?.(
        [{ opacity: 0, transform: "translateY(12px)" }, { opacity: 1, transform: "none" }],
        { duration: 360, easing: "cubic-bezier(0.22, 1, 0.36, 1)" },
      );
    }
  }, [pathname]);

  // Bấm ra ngoài thanh menu thì đóng nhóm đang mở.
  useEffect(() => {
    if (!openGroup) return;
    const onClick = (e: MouseEvent) => {
      if (!navRef.current?.contains(e.target as Node)) setOpenGroup(null);
    };
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && setOpenGroup(null);
    document.addEventListener("mousedown", onClick);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onClick);
      document.removeEventListener("keydown", onKey);
    };
  }, [openGroup]);

  // Số việc đang chờ (đơn chờ duyệt / kiện chờ tiếp nhận), làm mới mỗi lần đổi trang.
  const role = user?.role;
  useEffect(() => {
    if (isDemo || !role || !NAV_BADGE_PATHS[role]) return setBadge(null);
    let active = true;
    const base = { code: "", status: "", from: "", to: "", stationId: "", sort: "" };
    const job =
      role === "DISPATCHER"
        ? orderService.list({ ...base, status: "PENDING" }, 1, 1)
        : receiptService.list({ ...base, status: "SCHEDULED" }, 1, 1);
    job.then((p) => active && setBadge(p.total)).catch(() => active && setBadge(null));
    return () => {
      active = false;
    };
  }, [role, isDemo, pathname]);

  if (!user) return null; // RequireAuth đã chặn, chỉ để thỏa kiểu TypeScript

  const menu = getMenuForRole(user.role);

  // Chỉ MỘT mục được sáng: mục khớp đường dẫn dài nhất (chính xác hoặc là trang con).
  // Vd /deliveries/new chỉ sáng "Tạo yêu cầu", còn /deliveries/123 sáng "Đơn giao hàng".
  const matches = (to: string) =>
    to === "/" ? pathname === "/" : pathname === to || pathname.startsWith(`${to}/`);
  const activeTo = menu
    .filter((i) => matches(i.to))
    .sort((a, b) => b.to.length - a.to.length)[0]?.to;

  const entries = getNavEntries(user.role);

  const scrollTop = () => window.scrollTo({ top: 0, left: 0, behavior: "smooth" });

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
      {i.to === NAV_BADGE_PATHS[user.role] && !!badge && (
        <span className="nav-badge" aria-label={`${badge} việc đang chờ`}>
          {badge > 99 ? "99+" : badge}
        </span>
      )}
    </NavLink>
  );

  return (
    <div className="site">
      {isDemo && (
        <div className="topbar">
          <div className="topbar-inner">
            <span className="demo-tag">DEMO</span>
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
          </div>
        </div>
      )}

      <header className="site-header">
        <div className="site-header-inner">
          <Link to="/" aria-label="Về trang chủ">
            <Brand />
          </Link>

          <nav
            ref={navRef}
            className={`main-nav ${mobileOpen ? "open" : ""}`}
            aria-label="Menu chính"
          >
            {entries.map((entry) =>
              entry.kind === "link" ? (
                renderLink(entry.item)
              ) : (
                <div className="nav-group" key={entry.label}>
                  <button
                    type="button"
                    className={`nav-group-btn ${
                      entry.items.some((i) => i.to === activeTo) ? "active" : ""
                    }`}
                    aria-expanded={openGroup === entry.label}
                    aria-haspopup="true"
                    onClick={() =>
                      setOpenGroup((g) => (g === entry.label ? null : entry.label))
                    }
                  >
                    {entry.label} <ChevronDown size={16} />
                  </button>
                  {(openGroup === entry.label || mobileOpen) && (
                    <div className="nav-group-menu">{entry.items.map(renderLink)}</div>
                  )}
                </div>
              ),
            )}
          </nav>

          <div className="header-actions">
            {["CUSTOMER", "DISPATCHER", "STATION_OPERATOR"].includes(user.role) && !isDemo && (
              <NotificationBell userId={user.id} />
            )}
            <Link className="user" to="/profile" title={`Hồ sơ của tôi · ${user.email}`}>
              <span className="avatar" style={avatarColor(user.id)}>
                {initials(user.fullName)}
              </span>
              <span className="user-text">
                <span className="user-name">{user.fullName}</span>
                <small className="user-role">{ROLE_LABELS[user.role]}</small>
              </span>
            </Link>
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
        <div className="container" ref={pageRef}>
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
              {entries.flatMap((e) => (e.kind === "link" ? [e.item] : e.items)).slice(0, 6).map((i) => (
                <li key={`${i.to}-${i.label}`}>
                  <Link to={i.to} onClick={scrollTop}>
                    {i.label}
                  </Link>
                </li>
              ))}
            </ul>
          </div>
          <div className="footer-col">
            <h4>Hỗ trợ khách hàng</h4>
            <div className="footer-social">
              <a
                href={`${window.location.protocol}//${window.location.hostname}:${import.meta.env.VITE_MOBILE_PORT ?? "5174"}`}
                target="_blank"
                rel="noopener noreferrer"
                title="Mở app mobile (Flutter) trong tab mới"
              >
                <span className="footer-social-icon">
                  <Smartphone size={22} strokeWidth={1.8} aria-hidden="true" />
                </span>
                <span>Mở app mobile</span>
              </a>
              <a href="tel:0899989650" title="Gọi hỗ trợ">
                <span className="footer-social-icon">
                  <Phone size={22} strokeWidth={1.8} aria-hidden="true" />
                </span>
                <span>0899.989.650</span>
              </a>
              <a
                href="https://www.facebook.com/le.hoang.luan.485471"
                target="_blank"
                rel="noopener noreferrer"
                title="Mở Facebook trong tab mới"
              >
                <span className="footer-social-icon">
                  <FacebookLogo />
                </span>
                <span>Lê Hoàng Luân</span>
              </a>
            </div>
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
                <Link to="/profile" onClick={scrollTop}>
                  Hồ sơ
                </Link>
              </li>
              <li>
                <button type="button" onClick={handleLogout}>
                  Đăng xuất
                </button>
              </li>
            </ul>
          </div>
        </div>
      </footer>
    </div>
  );
}
