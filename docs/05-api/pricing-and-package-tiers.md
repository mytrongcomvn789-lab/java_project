# Giá cước mô phỏng và phân loại kiện hàng

## Mục tiêu và phạm vi

Khách thấy giá dự kiến trước khi gửi đơn; giá được lưu cùng đơn để thay đổi bảng giá sau này không tác động đơn đã tạo. Đây là mô phỏng tính cước, **chưa thu tiền** và chưa nối cổng thanh toán. Giới hạn hàng hiện có của hệ thống (tối đa 5 kg, mỗi cạnh tối đa 50 cm) vẫn áp dụng.

## Quy tắc loại kiện

| Loại | Điều kiện đồng thời | Phụ phí mặc định |
| --- | --- | ---: |
| Nhỏ | Nặng ≤ 1 kg, cạnh dài nhất ≤ 25 cm, thể tích ≤ 8.000 cm³ | 0 đ |
| Trung | Không thuộc loại nhỏ; nặng ≤ 3 kg, cạnh dài nhất ≤ 40 cm, thể tích ≤ 30.000 cm³ | 5.000 đ |
| Cồng kềnh | Các kiện hợp lệ còn lại | 10.000 đ |

Điều kiện được xét từ trên xuống. Giá mặc định: phí cơ bản 15.000 đ và 3.000 đ/km. Tổng = phí cơ bản + phụ phí loại kiện + phí quãng đường; phí quãng đường làm tròn **lên** theo 1.000 đ. Quãng đường là tổng ba đoạn đường chim bay: địa chỉ lấy → trạm gửi → trạm nhận → địa chỉ giao. Nếu trạm thiếu tọa độ, hệ thống dùng khoảng cách trực tiếp hai địa chỉ và đánh dấu `approximate=true`. Đây không phải giá vận chuyển thực tế theo đường bộ.

## API và quyền

| API | Vai trò | Tác dụng |
| --- | --- | --- |
| `GET /v1/pricing/policy` | Đã đăng nhập | Xem bảng giá hiện hành |
| `PUT /v1/pricing/policy` | `SYSTEM_ADMIN` | Cập nhật `baseFee`, `mediumFee`, `bulkyFee`, `perKmFee`; ghi audit |
| `POST /v1/orders/quote` | `CUSTOMER` | Body giống tạo đơn, trả `PriceQuote` trước khi gửi |
| `POST /v1/orders` | `CUSTOMER` | Tính lại trên server và lưu bản chụp giá trong đơn |
| `GET /v1/orders/{id}/price-preview?pickupStationId=...&dropoffStationId=...` | `DISPATCHER` | Xem giá theo trạm định chọn |
| `POST /v1/orders/{id}/price-proposal` | `DISPATCHER` | Body gồm hai ID trạm và header `If-Match`; đề nghị giá tăng |
| `POST /v1/orders/{id}/accept-price` | Chủ đơn | Header `If-Match`; đồng ý giá mới |
| `POST /v1/orders/{id}/approve` | `DISPATCHER` | Khi tăng giá, chỉ duyệt sau khi khách đồng ý đúng cặp trạm |

`PriceQuote` gồm `tier`, `distanceKm`, `baseFee`, `categoryFee`, `distanceFee`, `totalFee`, `perKmFee`, `policyRevision`, `approximate`. `OrderDetail` thêm `price`, `proposedPrice`, `proposedPriceAccepted` và cặp trạm được đề nghị. Giá tăng chưa được khách chấp nhận thì API duyệt trả 409 `PRICE_CONFIRMATION_REQUIRED`. Giá giảm hoặc giữ nguyên được duyệt ngay. Đơn cũ có `price=null` vẫn xem và duyệt được.

## Giao diện và vận hành

- Web/mobile khách: xem chi tiết giá ở biểu mẫu trước khi gửi; chi tiết đơn hiện giá đã lưu. Khi điều phối đề nghị giá tăng, khách xem giá mới và bấm đồng ý.
- Web/mobile điều phối: xem lại giá khi chọn trạm. Nếu giá tăng, gửi đề nghị và chờ khách; nếu không tăng, duyệt như cũ.
- Web quản trị: `Cấu hình hệ thống → Bảng giá giao hàng demo`; chỉ `SYSTEM_ADMIN` lưu được bảng giá. Mỗi lần lưu tạo phiên bản mới và audit.
- Cơ sở dữ liệu SQL Server đã chạy phiên bản cũ: chạy `backend/scripts/2026-12-pricing.sql` **một lần** trước khi khởi động backend mới. Cột giá của đơn cũ để trống, không tính hồi tố. Cài mới dùng `backend/scripts/3.6-orders.sql`.

## Kiểm thử cần thực hiện

1. Tạo báo giá và đơn nhỏ/trung/cồng kềnh ở các ngưỡng 1 kg, 3 kg, 25/40 cm, 8.000/30.000 cm³.
2. Cập nhật bảng giá bằng tài khoản quản trị; kiểm tra đơn cũ giữ nguyên `price`, đơn mới dùng phiên bản mới.
3. Điều phối chọn trạm làm giá tăng; duyệt trước khi khách đồng ý phải bị chặn. Khách đồng ý, điều phối tải lại và duyệt thành công.
4. Đổi sang cặp trạm khác sau khi khách đồng ý: phải đề nghị lại nếu giá tăng.
5. Đơn cũ `price=null`, tọa độ trạm thiếu, lỗi mạng và phiên bản đơn đã thay đổi.
