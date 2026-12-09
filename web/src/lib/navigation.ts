import {
  Activity,
  BarChart3,
  LayoutDashboard,
  MapPin,
  MapPinOff,
  PackageCheck,
  PackagePlus,
  PackageSearch,
  Plane,
  Radar,
  ScrollText,
  Settings,
  ShieldCheck,
  Sparkles,
  TrendingUp,
  UserCircle,
  Users,
  Warehouse,
  type LucideIcon,
} from "lucide-react";
import type { RoleName } from "../types/api";

export interface NavItem {
  to: string;
  label: string;
  icon: LucideIcon;
  end?: boolean;
  roles: RoleName[] | "ALL";
  summary?: string; // mô tả ngắn của trang
  features?: string[]; // các use case của trang (theo sơ đồ use case)
}

// Menu theo vai trò, bám sát SRS (FR-01 → FR-10) và sơ đồ use case.
// Các trang ngoài "/" và "/profile" hiện là trang tạm, sẽ được làm ở các task sau.
export const NAV_ITEMS: NavItem[] = [
  { to: "/", label: "Trang chủ", icon: LayoutDashboard, end: true, roles: "ALL" },

  // ===== Khách hàng =====
  {
    to: "/deliveries/new",
    label: "Tạo yêu cầu giao hàng",
    icon: PackagePlus,
    roles: ["CUSTOMER"],
    summary: "Gửi yêu cầu giao hàng mới bằng drone.",
    features: [
      "Nhập thông tin kiện hàng (trọng lượng, kích thước, mô tả)",
      "Chọn địa chỉ giao hàng",
      "Hệ thống ước tính thời gian giao (ETA)",
      "Gửi yêu cầu, trạng thái ban đầu là Chờ xử lý",
    ],
  },
  {
    to: "/deliveries",
    label: "Đơn giao hàng của tôi",
    icon: PackageSearch,
    roles: ["CUSTOMER"],
    summary: "Xem, theo dõi và quản lý các đơn giao hàng của bạn.",
    features: [
      "Xem danh sách đơn và trạng thái",
      "Cập nhật hoặc hủy yêu cầu khi đủ điều kiện",
      "Theo dõi tiến trình giao hàng (vị trí, ETA)",
      "Báo sự cố khi kiện chờ người nhận",
    ],
  },
  {
    to: "/addresses",
    label: "Địa chỉ giao hàng",
    icon: MapPin,
    roles: ["CUSTOMER"],
    summary: "Quản lý các địa chỉ giao hàng của bạn.",
    features: [
      "Thêm, sửa, xóa địa chỉ giao hàng",
      "Chọn địa chỉ khi tạo yêu cầu",
    ],
  },
  {
    to: "/assistant",
    label: "Trợ lý AI",
    icon: Sparkles,
    roles: ["CUSTOMER"],
    summary: "Được AI hỗ trợ về đơn hàng và quá trình giao hàng.",
    features: ["Chat với AI Assistant", "Tóm tắt thông tin giao hàng"],
  },

  // ===== Điều phối viên =====
  // Một trang đơn hàng duy nhất; chip trạng thái thay cho các trang Chờ duyệt / Lịch giao / Thất bại riêng.
  {
    to: "/deliveries",
    label: "Đơn hàng",
    icon: PackageSearch,
    roles: ["DISPATCHER"],
    summary: "Duyệt, lên lịch, xử lý giao thất bại và theo dõi mọi đơn trong phạm vi trạm.",
    features: [
      "Duyệt hoặc từ chối yêu cầu mới",
      "Lên lịch giao cho đơn đã duyệt",
      "Giao lại hoặc hoàn đơn giao thất bại",
      "Theo dõi tiến trình giao hàng",
    ],
  },

  // ===== Trạm =====
  {
    to: "/stations",
    label: "Danh sách trạm",
    icon: Warehouse,
    end: true,
    roles: "ALL",
    summary: "Xem thông tin, vị trí, sức chứa và trạng thái các trạm.",
    features: ["Xem danh sách trạm", "Quản lý thông tin trạm theo quyền"],
  },

  {
    to: "/airspace",
    label: "Vùng cấm bay",
    icon: MapPinOff,
    roles: ["LOGISTICS_MANAGER", "SYSTEM_ADMIN"],
    summary: "Bật/tắt cấm bay drone theo phường, xã, đặc khu.",
    features: ["Xem ranh giới phường/xã trên bản đồ", "Bật/tắt cấm bay, ghi chú lý do"],
  },
  {
    to: "/stations/monitoring",
    label: "Giám sát trạm",
    icon: Radar,
    roles: ["DISPATCHER", "STATION_OPERATOR", "LOGISTICS_MANAGER"],
    summary:
      "Theo dõi trạng thái vận hành, kết nối, chỗ đang giữ và số kiện của từng trạm.",
    features: [
      "Xem trạng thái và số kiện của trạm",
      "Đổi trạng thái vận hành theo quyền",
    ],
  },

  {
    to: "/dispatch/drones",
    label: "Điều phối drone",
    icon: Plane,
    roles: ["DISPATCHER", "STATION_OPERATOR", "LOGISTICS_MANAGER"],
    summary: "Drone dùng chung giữa các trạm: chọn drone, đặt trước chỗ sạc, tính thời gian chờ.",
    features: ["Xem đội drone", "Xem kế hoạch điều phối của từng đơn", "Phân công hoặc tính lại drone (nhân viên trạm)"],
  },
  {
    to: "/station/availability",
    label: "Tình trạng sẵn sàng",
    icon: Activity,
    roles: ["STATION_OPERATOR"],
    summary: "Theo dõi trạng thái và khả năng sẵn sàng của trạm.",
    features: ["Theo dõi tình trạng sẵn sàng của trạm"],
  },
  {
    to: "/station/parcels",
    label: "Tiếp nhận kiện hàng",
    icon: PackageCheck,
    roles: ["STATION_OPERATOR"],
    summary: "Kiểm tra và tiếp nhận kiện hàng tại trạm.",
    features: [
      "Kiểm tra kiện hàng tại trạm",
      "Xác nhận tiếp nhận / lấy kiện, đơn chuyển sang Đang chuẩn bị",
    ],
  },
  {
    to: "/deliveries",
    label: "Theo dõi giao hàng",
    icon: PackageSearch,
    roles: ["STATION_OPERATOR"],
    summary: "Theo dõi và cập nhật trạng thái giao hàng liên quan đến trạm.",
    features: [
      "Theo dõi trạng thái giao hàng",
      "Cập nhật trạng thái giao hàng",
    ],
  },

  // ===== Quản lý hậu cần =====
  {
    to: "/dashboard",
    label: "Dashboard",
    icon: LayoutDashboard,
    roles: ["LOGISTICS_MANAGER"],
    summary: "Tổng quan hoạt động giao hàng với biểu đồ và bộ lọc thời gian.",
    features: [
      "Xem tổng quan số đơn theo thời gian",
      "Biểu đồ số đơn theo ngày và trạng thái",
      "Thống kê tỷ lệ giao, hoàn, hủy",
      "Theo dõi tải trạm trong khung giờ hiện tại",
    ],
  },
  {
    to: "/reports",
    label: "Thống kê & báo cáo",
    icon: BarChart3,
    roles: ["LOGISTICS_MANAGER"],
    summary: "Báo cáo và thống kê hoạt động giao hàng.",
    features: [
      "Thống kê số lượng đơn hàng",
      "Số đơn đang xử lý, đã giao và giao thất bại",
      "Báo cáo hoạt động giao hàng",
    ],
  },
  {
    to: "/performance",
    label: "Hiệu suất hoạt động",
    icon: TrendingUp,
    roles: ["LOGISTICS_MANAGER"],
    summary: "Theo dõi hiệu suất hoạt động của các trạm.",
    features: ["Theo dõi hiệu suất hoạt động của các trạm"],
  },
  {
    to: "/ai-analytics",
    label: "Phân tích vận hành (AI)",
    icon: Sparkles,
    roles: ["LOGISTICS_MANAGER"],
    summary: "Phân tích dữ liệu vận hành với sự hỗ trợ của AI.",
    features: ["Phân tích dữ liệu vận hành"],
  },
  {
    to: "/deliveries",
    label: "Theo dõi giao hàng",
    icon: PackageSearch,
    roles: ["LOGISTICS_MANAGER"],
    summary: "Theo dõi trạng thái giao hàng trên toàn hệ thống.",
    features: ["Theo dõi trạng thái giao hàng"],
  },

  // ===== Quản trị viên =====
  {
    to: "/admin/users",
    label: "Quản lý tài khoản",
    icon: Users,
    roles: ["SYSTEM_ADMIN"],
    summary:
      "Tạo, cập nhật, phân vai trò và khóa / mở khóa tài khoản người dùng.",
    features: ["Xem, tạo, cập nhật tài khoản", "Khóa / mở khóa tài khoản"],
  },
  {
    to: "/admin/roles",
    label: "Vai trò & quyền",
    icon: ShieldCheck,
    roles: ["SYSTEM_ADMIN"],
    summary: "Quản lý vai trò và quyền truy cập.",
    features: ["Quản lý vai trò", "Quản lý quyền truy cập theo vai trò"],
  },
  {
    to: "/admin/settings",
    label: "Cấu hình hệ thống",
    icon: Settings,
    roles: ["SYSTEM_ADMIN"],
    summary: "Cấu hình các thông số của hệ thống.",
    features: ["Quản lý cấu hình hệ thống"],
  },
  {
    to: "/admin/audit-log",
    label: "Audit Log",
    icon: ScrollText,
    // Quản lý hậu cần chỉ xem (APDDMP-3); backend: GET /v1/audit-events
    roles: ["SYSTEM_ADMIN", "LOGISTICS_MANAGER"],
    summary: "Truy vết các thao tác quan trọng của người dùng và hệ thống.",
    features: ["Xem nhật ký hoạt động (Audit Log)"],
  },

  // ===== Chung cho mọi vai trò =====
  {
    to: "/profile",
    label: "Hồ sơ",
    icon: UserCircle,
    roles: "ALL",
    summary: "Xem và cập nhật thông tin cá nhân.",
  },
];

const allowed = (item: NavItem, role: RoleName) =>
  item.roles === "ALL" || item.roles.includes(role);

// Nhãn ngắn theo vai trò cho các trang dùng chung, gọi đúng việc người đó làm ở trang ấy.
const NAV_LABELS: Partial<Record<RoleName, Record<string, string>>> = {
  CUSTOMER: {
    "/addresses": "Quản lí địa chỉ",
  },
  STATION_OPERATOR: {
    "/station/parcels": "Tiếp nhận kiện",
    "/dispatch/drones": "Chuyến bay",
    "/deliveries": "Đơn tại trạm",
  },
  LOGISTICS_MANAGER: {
    "/dashboard": "Tổng quan",
    "/performance": "Hiệu suất",
    "/stations": "Quản lý trạm",
    "/deliveries": "Đơn hàng",
    "/admin/audit-log": "Nhật ký hệ thống",
  },
  SYSTEM_ADMIN: {
    "/admin/users": "Tài khoản",
    "/admin/settings": "Cấu hình",
    "/admin/audit-log": "Nhật ký hệ thống",
  },
};

const withRoleLabel = (item: NavItem, role: RoleName): NavItem => {
  const label = NAV_LABELS[role]?.[item.to];
  return label ? { ...item, label } : item;
};

export const getMenuForRole = (role: RoleName): NavItem[] =>
  NAV_ITEMS.filter((i) => allowed(i, role)).map((i) => withRoleLabel(i, role));

// Cách gom menu trên header: chuỗi = một liên kết đứng riêng (theo đường dẫn), đối tượng = nhóm xổ xuống.
// Mục nào của vai trò mà chưa được khai báo ở đây vẫn hiện (thành liên kết riêng) nên không bao giờ bị mất.
type NavLayoutEntry = string | { label: string; paths: string[] };

const NAV_LAYOUT: Record<RoleName, NavLayoutEntry[]> = {
  CUSTOMER: [
    "/",
    { label: "Đơn hàng", paths: ["/deliveries/new", "/deliveries"] },
    "/addresses",
    "/assistant",
  ],
  DISPATCHER: ["/deliveries", "/dispatch/drones", "/stations/monitoring"],
  STATION_OPERATOR: [
    "/station/parcels",
    "/dispatch/drones",
    "/deliveries",
    { label: "Trạm của tôi", paths: ["/stations/monitoring", "/station/availability"] },
  ],
  // Quản lý lấy Dashboard làm trang chủ ("Tổng quan").
  LOGISTICS_MANAGER: [
    "/dashboard",
    {
      label: "Báo cáo",
      paths: ["/reports", "/performance", "/ai-analytics", "/admin/audit-log"],
    },
    { label: "Trạm & drone", paths: ["/stations", "/stations/monitoring", "/dispatch/drones", "/airspace"] },
    "/deliveries",
  ],
  SYSTEM_ADMIN: ["/admin/users", "/admin/roles", "/admin/settings", "/airspace", "/admin/audit-log"],
};

export type NavEntry =
  | { kind: "link"; item: NavItem }
  | { kind: "group"; label: string; items: NavItem[] };

/** Menu của header đã gom nhóm. "Hồ sơ" không nằm ở đây vì đã có ở khối tài khoản (avatar). */
// Trang vẫn mở được (footer, đường dẫn) nhưng không đặt trên thanh menu của vai trò này.
const NAV_HIDDEN: Partial<Record<RoleName, string[]>> = {
  CUSTOMER: ["/stations"], // khách xem trạm gần nhất ngay ở sổ địa chỉ và form tạo đơn
  // Điều phối và nhân viên trạm không có trang chủ: vào thẳng hàng việc (Chờ duyệt / Tiếp nhận kiện).
  DISPATCHER: ["/", "/stations"], // vào thẳng "Đơn hàng"; đã có "Giám sát trạm"
  STATION_OPERATOR: ["/", "/stations"], // chỉ làm việc với trạm của mình
  LOGISTICS_MANAGER: ["/"], // "Tổng quan" (Dashboard) thay cho trang chủ
  SYSTEM_ADMIN: ["/", "/stations"], // vào thẳng "Tài khoản"
};

/** Trang có số đếm việc đang chờ cạnh tên mục menu. */
export const NAV_BADGE_PATHS: Partial<Record<RoleName, string>> = {
  DISPATCHER: "/deliveries", // số đơn chờ duyệt
  STATION_OPERATOR: "/station/parcels",
};

export const getNavEntries = (role: RoleName): NavEntry[] => {
  const hidden = NAV_HIDDEN[role] ?? [];
  const menu = getMenuForRole(role).filter((i) => i.to !== "/profile" && !hidden.includes(i.to));
  const used = new Set<string>();
  const entries: NavEntry[] = [];
  for (const entry of NAV_LAYOUT[role]) {
    if (typeof entry === "string") {
      const item = menu.find((i) => i.to === entry);
      if (item) {
        used.add(item.to);
        entries.push({ kind: "link", item });
      }
    } else {
      const items = entry.paths
        .map((p) => menu.find((i) => i.to === p))
        .filter((i): i is NavItem => !!i);
      items.forEach((i) => used.add(i.to));
      if (items.length === 1) entries.push({ kind: "link", item: items[0] });
      else if (items.length > 1) entries.push({ kind: "group", label: entry.label, items });
    }
  }
  menu.filter((i) => !used.has(i.to)).forEach((item) => entries.push({ kind: "link", item }));
  return entries;
};

// Các đường dẫn tạm (chưa có trang thật) - AppRouter dùng để tạo route.
export const PLACEHOLDER_PATHS: string[] = Array.from(
  new Set(
    NAV_ITEMS.map((i) => i.to).filter(
      (p) =>
        ![
          "/",
          "/profile",
          "/addresses",
          "/stations",
          "/stations/monitoring",
          "/deliveries",
          "/deliveries/new",
          "/dispatch/requests",
          "/dispatch/schedule",
          "/dispatch/failures",
          "/station/availability",
          "/dispatch/drones",
          "/station/parcels",
          "/admin/users",
          "/admin/roles",
          "/admin/settings",
          "/admin/audit-log",
          "/dashboard",
          "/assistant",
          "/ai-analytics",
          "/airspace",
        ].includes(p),
    ),
  ),
);

// Cùng một đường dẫn có thể có nhãn khác nhau theo vai trò (vd /deliveries).
export const findNavItem = (
  path: string,
  role?: RoleName,
): NavItem | undefined =>
  (role
    ? getMenuForRole(role).find((i) => i.to === path)
    : undefined) ?? NAV_ITEMS.find((i) => i.to === path);
