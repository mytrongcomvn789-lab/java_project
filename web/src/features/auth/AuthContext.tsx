import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import type { ReactNode } from "react";
import { IS_DEMO_AUTH } from "../../lib/env";
import { tokenStorage } from "../../lib/token";
import { userStorage } from "../../lib/session";
import { authService } from "../../lib/authService";
import { realtime } from "../../lib/realtime";
import { buildDemoUser } from "../../lib/demoAuth";
import type { AuthUser, RoleName } from "../../types/api";

interface AuthContextValue {
  user: AuthUser | null;
  loading: boolean;
  isDemo: boolean;
  login: (email: string, password: string) => Promise<void>;
  demoLogin: (role: RoleName) => void;
  logout: () => void;
  updateProfile: (profile: AuthUser) => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

// Khôi phục phiên từ localStorage (không gọi API nên không phụ thuộc task nào khác).
const restoreSession = (): AuthUser | null => {
  const saved = userStorage.get();
  if (!saved) return null;
  if (!IS_DEMO_AUTH && !tokenStorage.exists()) return null;
  return saved;
};

// Thông báo giữ qua lần tải lại trang (chỉ trong tab này).
const SWITCH_NOTICE_KEY = "sd_session_switch_notice";

const takeSwitchNotice = (): string => {
  try {
    const notice = sessionStorage.getItem(SWITCH_NOTICE_KEY) ?? "";
    sessionStorage.removeItem(SWITCH_NOTICE_KEY);
    return notice;
  } catch {
    return "";
  }
};

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<AuthUser | null>(restoreSession);
  const [loading] = useState(false);
  const [switchNotice, setSwitchNotice] = useState(takeSwitchNotice);

  // Các tab dùng chung token trong localStorage. Tab khác đăng nhập tài khoản khác hoặc đăng xuất
  // thì tab này phải theo ngay, không được tiếp tục gửi yêu cầu bằng token của người khác.
  const userRef = useRef(user);
  userRef.current = user;
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.storageArea !== localStorage || (e.key !== userStorage.key && e.key !== null)) return;
      const current = userRef.current;
      const next = e.key === null ? null : userStorage.parse(e.newValue);
      if (current && next && current.id === next.id) {
        setUser(next); // cùng người, chỉ cập nhật hồ sơ
        return;
      }
      if (!current && !next) return;
      realtime.disconnect();
      if (!next) {
        setUser(null);
        setSwitchNotice("Bạn đã đăng xuất ở một tab khác.");
        return;
      }
      // Đổi sang người khác: tải lại trang để không còn form hay dữ liệu của tài khoản trước.
      try {
        sessionStorage.setItem(SWITCH_NOTICE_KEY,
          `Tab này đã chuyển sang tài khoản ${next.email} vì bạn vừa đăng nhập ở một tab khác.`);
      } catch {
        // Không lưu được thông báo thì vẫn tải lại để dùng đúng tài khoản.
      }
      window.location.assign(import.meta.env.BASE_URL);
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, []);

  // apiClient báo 401 (token hết hạn/không hợp lệ) → đăng xuất
  useEffect(() => {
    const onUnauthorized = () => {
      realtime.disconnect();
      userStorage.clear();
      setUser(null);
    };
    window.addEventListener("sd:unauthorized", onUnauthorized);
    return () => window.removeEventListener("sd:unauthorized", onUnauthorized);
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    // authService.login đã lưu access + refresh token, trả về hồ sơ người dùng.
    const profile = await authService.login({ email, password });
    const loggedIn: AuthUser = {
      id: profile.id,
      email: profile.email,
      fullName: profile.fullName,
      role: profile.role,
    };
    userStorage.set(loggedIn);
    setUser(loggedIn);
  }, []);

  const demoLogin = useCallback((role: RoleName) => {
    const demoUser = buildDemoUser(role);
    userStorage.set(demoUser);
    setUser(demoUser);
  }, []);

  const logout = useCallback(() => {
    realtime.disconnect(); // đóng WebSocket và dọn mọi đăng ký trước khi xóa phiên
    // Thu hồi refresh token ở backend (lỗi mạng cũng không chặn đăng xuất cục bộ).
    // authService.logout tự xóa token khi xong; giao diện đăng xuất ngay.
    void authService.logout().catch(() => undefined);
    userStorage.clear();
    setUser(null);
  }, []);

  const updateProfile = useCallback((profile: AuthUser) => {
    const updated: AuthUser = {
      id: profile.id,
      email: profile.email,
      fullName: profile.fullName,
      role: profile.role,
    };
    userStorage.set(updated);
    setUser(updated);
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      loading,
      isDemo: IS_DEMO_AUTH,
      login,
      demoLogin,
      logout,
      updateProfile,
    }),
    [user, loading, login, demoLogin, logout, updateProfile],
  );

  return (
    <AuthContext.Provider value={value}>
      {switchNotice && (
        <div role="alert" className="session-switch-notice">
          <span>{switchNotice}</span>
          <button type="button" onClick={() => setSwitchNotice("")}>
            Đóng
          </button>
        </div>
      )}
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth phải dùng bên trong <AuthProvider>");
  return ctx;
}
