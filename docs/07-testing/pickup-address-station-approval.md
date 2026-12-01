# Kiểm thử luồng địa chỉ lấy hàng và duyệt trạm

Ngày kiểm tra: 02/12/2026. Môi trường: backend H2 với dữ liệu demo; web Vite; mobile Flutter.

## Mục tiêu

- Đơn mới PENDING lưu địa chỉ lấy hàng và hai trạm gợi ý; hai trạm chính thức rỗng.
- Chỉ điều phối viên thấy đơn theo trạm gợi ý. Nhân viên trạm chỉ xem được sau khi duyệt.
- Duyệt đơn chốt hai trạm ACTIVE khác nhau; web cho đổi hai trạm trước khi xác nhận.
- Màn chi tiết và theo dõi không lỗi khi đơn chưa có trạm chính thức.

## Kết quả

| Kiểm tra | Kết quả |
|---|---|
| `mvn test` (backend) | Qua, không có test lỗi. |
| Test tích hợp tạo đơn, gợi ý trạm, quyền xem và duyệt | Qua; `OrderReviewIntegrationTest` 25 test, 0 lỗi. |
| `npm run build` (web) | Qua, TypeScript và Vite build thành công. |
| `flutter test --no-pub` (mobile) | Qua, 441 test. |
| Web demo: đăng nhập điều phối, xem đơn PENDING | Qua; danh sách có 3 đơn demo chờ duyệt. |
| Web demo: chi tiết đơn PENDING | Qua; hiện địa chỉ lấy hàng, hai trạm chính thức là “Chờ điều phối xác nhận”. |
| Web demo: mở form duyệt | Qua; hai trạm gợi ý được chọn sẵn, danh sách có khoảng cách. |
| Web demo: xác nhận duyệt một đơn H2 | Qua; trạng thái thành APPROVED, hai trạm chính thức và lịch sử được cập nhật. |

Kiểm thử web dùng dữ liệu H2 tạm thời, không thay đổi đơn trên cơ sở dữ liệu thật. Trước khi dùng SQL Server đã có dữ liệu, chạy `backend/scripts/2026-12-pending-station-suggestions.sql` theo quy trình nâng cấp cơ sở dữ liệu của nhóm.
