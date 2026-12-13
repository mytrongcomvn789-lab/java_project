# Cước phí mô phỏng theo cặp trạm

Đây là báo giá demo, chưa thu tiền. Backend là nguồn tính cước duy nhất; web và mobile không tự tính giá. Giới hạn kiện hiện tại là tối đa 5 kg và mỗi cạnh tối đa 50 cm. Kiện vượt giới hạn bị từ chối.

## Phân loại kiện

Cân nặng tính cước (kg) = `max(cân nặng thực (g)/1000, dài × rộng × cao (cm³)/5000)`.

| Loại | Điều kiện | Phí cơ bản |
| --- | --- | ---: |
| Nhỏ (`SMALL`) | Cân nặng tính cước ≤ 1 kg và cạnh dài nhất ≤ 30 cm | 15.000 đ |
| Trung (`MEDIUM`) | Không phải nhỏ; cân nặng tính cước ≤ 3 kg và cạnh dài nhất ≤ 50 cm | 25.000 đ |
| Cồng kềnh (`BULKY`) | Các kiện hợp lệ còn lại | 40.000 đ |

API lưu phí cơ bản chung (`baseFee`) và phụ phí loại kiện (`categoryFee`): mặc định lần lượt là 15.000 đ, cộng 0 / 10.000 / 25.000 đ. Chưa có phụ phí khác hoặc ưu đãi.

## Khoảng cách và công thức

Khoảng cách là **đường chim bay giữa trạm gửi và trạm nhận** bằng haversine. Không cộng đoạn địa chỉ khách → trạm. Hai trạm phải khác nhau, đang `ACTIVE` và có tọa độ hợp lệ; thiếu tọa độ thì API không báo giá. Bốn trạm demo có thể tạo sáu cặp không thứ tự; cùng một cặp có cùng cước theo cả hai chiều.

| Đoạn đường | Đơn giá mặc định |
| --- | ---: |
| 5 km đầu | 1.000 đ/km |
| Trên 5 đến 15 km | 750 đ/km |
| Trên 15 km | 500 đ/km |

`distanceFee = ceil((min(km,5)×1000 + min(max(km−5,0),10)×750 + max(km−15,0)×500) / 1000) × 1000`.

`totalFee = baseFee + categoryFee + distanceFee`. Ví dụ kiện nhỏ đi 12 km: 15.000 + ceil((5×1.000 + 7×750) làm tròn lên nghìn) = 15.000 + 11.000 = **26.000 đ**. Tổng cước tăng theo khoảng cách; chỉ đơn giá của những km tiếp theo giảm. Trường `perKmFee` trong bảng giá và bản chụp đơn là đơn giá **5 km đầu**; hai bậc tiếp theo luôn bằng 75% và 50% của mức này.

## API và quyền

| API | Vai trò | Tác dụng |
| --- | --- | --- |
| `GET /v1/pricing/policy` | Đã đăng nhập | Xem bảng giá hiện hành |
| `GET /v1/pricing/station-distances` | Điều phối, quản lý hậu cần, quản trị | Liệt kê mọi cặp trạm ACTIVE, khoảng cách và phí khoảng cách theo bảng giá hiện hành; cặp thiếu tọa độ trả `null` cho hai giá trị này |
| `PUT /v1/pricing/policy` | `SYSTEM_ADMIN` | Cập nhật phí cơ bản, phụ phí trung/cồng kềnh, đơn giá 5 km đầu; tạo phiên bản mới và audit |
| `POST /v1/orders/quote` | `CUSTOMER` | Báo giá theo trạm gợi ý trước khi gửi đơn |
| `POST /v1/orders` | `CUSTOMER` | Backend tính lại và lưu bản chụp giá |
| `GET /v1/orders/{id}/price-preview?pickupStationId=...&dropoffStationId=...` | `DISPATCHER` | Xem giá theo cặp trạm được chọn |
| `POST /v1/orders/{id}/price-proposal` | `DISPATCHER` | Đề nghị giá tăng, kèm `If-Match` |
| `POST /v1/orders/{id}/accept-price` | Chủ đơn | Đồng ý giá tăng, kèm `If-Match` |
| `POST /v1/orders/{id}/approve` | `DISPATCHER` | Chốt trạm và giá; giá tăng phải được khách đồng ý trước |

`PriceQuote` gồm `tier`, `distanceKm`, `baseFee`, `categoryFee`, `distanceFee`, `totalFee`, `perKmFee`, `policyRevision`, `approximate`, `pickupStationName`, `dropoffStationName`. API báo giá và xem trước khi đổi trạm trả tên cặp trạm; bản chụp giá lưu trên đơn chỉ giữ các con số, nên hai tên có thể `null` khi đọc chi tiết. Với cặp trạm đủ tọa độ, `approximate=false`. Đơn cũ có `price=null` vẫn đọc và duyệt được. Khi đổi trạm, backend tính lại bằng **phiên bản đơn giá đã báo cho khách**, không áp bảng giá mới. Giá giảm hoặc bằng được duyệt ngay; giá tăng cần đề nghị và xác nhận của khách. Đổi cặp trạm sau khi khách đồng ý phải xin xác nhận lại nếu vẫn tăng giá.

Web/mobile hiển thị báo giá và chi tiết; trang quản trị cho sửa bảng giá demo và xem tất cả cặp trạm. SQL Server đã có dữ liệu cần chạy `backend/scripts/3.6-order-pricing.sql` một lần trước khi dùng backend mới. Cài mới dùng `backend/scripts/3.6-orders.sql`. Không tính hồi tố cho đơn cũ.
