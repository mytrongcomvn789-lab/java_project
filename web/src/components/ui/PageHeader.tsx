import type { ReactNode } from "react";

interface Props {
  title: string;
  subtitle?: string;
  code?: string; // mã yêu cầu SRS (không còn hiển thị, giữ để không phải sửa nơi gọi)
  crumbs?: string[]; // breadcrumb cũ: không còn hiển thị, menu trên đã cho biết đang ở đâu
  actions?: ReactNode; // nút bên phải tiêu đề (vd "Thêm", "Tạo đơn")
}

// Đầu trang chung cho mọi vai trò: tiêu đề + mô tả ngắn, nút thao tác chính ở bên phải.
export default function PageHeader({ title, subtitle, actions }: Props) {
  return (
    <header className="cx-head page-head">
      <div>
        <h1>{title}</h1>
        {subtitle && <p>{subtitle}</p>}
      </div>
      {actions}
    </header>
  );
}
