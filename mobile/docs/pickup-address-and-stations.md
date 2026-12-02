# Mobile: địa chỉ lấy hàng và xác nhận trạm

## Luồng khách hàng

- Form tạo và sửa đơn chọn hai địa chỉ từ sổ địa chỉ: nơi lấy hàng và người nhận.
- `POST/PUT /v1/orders` gửi `pickupAddressId`, `recipientAddressId` và `package`. Không gửi ID trạm.
- Khi sửa đơn cũ, khách chọn lại cả hai địa chỉ vì API chi tiết chỉ lưu bản chụp, không có ID trong sổ địa chỉ.
- Đơn `PENDING` có thể chưa có trạm chính thức. Chi tiết đơn hiển thị nơi lấy hàng nếu có.

## Luồng điều phối

- Trước khi duyệt, app gọi `GET /v1/orders/{id}/station-suggestions`.
- Dialog hiển thị trạm ACTIVE theo khoảng cách, chọn sẵn cặp gần nhất và cho đổi. Hai trạm phải khác nhau.
- `POST /v1/orders/{id}/approve` gửi đủ `pickupStationId` và `dropoffStationId` cùng `If-Match`.
- Nếu tải gợi ý thất bại, app không gửi yêu cầu duyệt.

## Kiểm thử

- Test model/API: body tạo đơn không còn trường trạm.
- Test form: thiếu địa chỉ thì không gửi; đủ hai địa chỉ thì gửi đúng body.
- Test điều phối: gửi cặp trạm và phiên bản khi duyệt.

Chạy tại `mobile`: `flutter test test/customer_orders_api_test.dart test/order_form_test.dart test/edit_order_test.dart test/dispatcher_test.dart`.

Kết quả kiểm thử ngày 01/12/2026: 75 test liên quan và toàn bộ 441 test mobile đều qua. `flutter analyze` không báo lỗi hay cảnh báo mức warning; còn 60 thông báo mức info (chủ yếu deprecation `material.dart` từ Flutter SDK hiện tại).
