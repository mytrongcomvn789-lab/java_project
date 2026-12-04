import type { AuthUser } from "../types/api";

const USER_KEY = "sd_user";

// Lưu thông tin người dùng đang đăng nhập để tải lại trang vẫn giữ phiên.
export const userStorage = {
  /** Khóa trong localStorage; tab khác đổi khóa này nghĩa là đổi tài khoản hoặc đăng xuất. */
  key: USER_KEY,
  parse: (raw: string | null): AuthUser | null => {
    try {
      return raw ? (JSON.parse(raw) as AuthUser) : null;
    } catch {
      return null;
    }
  },
  get: (): AuthUser | null => {
    try {
      return userStorage.parse(localStorage.getItem(USER_KEY));
    } catch {
      return null;
    }
  },
  set: (user: AuthUser) => localStorage.setItem(USER_KEY, JSON.stringify(user)),
  clear: () => localStorage.removeItem(USER_KEY),
};
