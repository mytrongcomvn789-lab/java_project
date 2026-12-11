import { Component, type ReactNode } from "react";

// Lỗi khi vẽ giao diện sẽ làm React gỡ cả trang (trắng xóa). Bắt lại để người dùng tải lại được và đọc được lỗi.
export default class ErrorBoundary extends Component<{ children: ReactNode }, { error: Error | null }> {
  state: { error: Error | null } = { error: null };

  static getDerivedStateFromError(error: Error) {
    return { error };
  }

  render() {
    const { error } = this.state;
    if (!error) return this.props.children;
    return (
      <div role="alert" style={{ padding: 40 }}>
        <h2>Trang gặp lỗi</h2>
        <p>Hãy tải lại trang. Nếu vẫn bị, chụp màn hình dòng lỗi bên dưới.</p>
        <pre style={{ whiteSpace: "pre-wrap" }}>{String(error.stack || error.message)}</pre>
        <button type="button" onClick={() => window.location.reload()}>
          Tải lại trang
        </button>
      </div>
    );
  }
}
