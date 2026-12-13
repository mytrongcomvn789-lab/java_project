# Nhật ký kiểm thử giao diện (mobile + web)

Ghi lại từng bước đã kiểm thử, kết quả thật và chỗ còn lỗi hoặc chưa kiểm chứng. Ngày chạy: 25 đến 28/11/2026.

## 1. Tài khoản demo

Mật khẩu chung: `Demo@12345`. Chỉ có khi backend chạy với profile `demo` (xem `docs/08-deployment/dev-demo-data.md`). **Không dùng ở môi trường thật**.

| Email | Họ tên | Vai trò | Dùng được trên |
|---|---|---|---|
| customer@demo.local | Nguyễn Văn An | Khách hàng | Web, mobile |
| dispatcher@demo.local | Trần Thị Bình | Điều phối viên | Web, mobile |
| operator@demo.local | Lê Minh Châu | Nhân viên trạm | Web, mobile |
| manager@demo.local | Phạm Quốc Dũng | Quản lý hậu cần | Web, mobile |
| admin@demo.local | Hoàng Thu Hà | Quản trị viên | Chỉ web |

Trạm mẫu: Bến Thành, Thủ Đức, Chợ Lớn, Bình Thạnh (mỗi trạm 8 thiết bị sạc).

Lưu ý: bài thử đổi mật khẩu trên mobile đã đổi tạm mật khẩu khách hàng rồi **đặt lại `Demo@12345`**.

## 2. Môi trường kiểm thử

| Thành phần | Cách chạy / địa chỉ |
|---|---|
| Backend | Spring Boot, cổng 5000 (`/api`), SQL Server, profile `sqlserver,demo` |
| Web | Vite, `http://localhost:5173` |
| Mobile | Flutter, emulator Android `emulator-5554`, gọi backend qua `10.0.2.2` |
| Geocoding | Nominatim; khi máy không có Internet trả 503, dùng `GeoStub` cổng 8099 để thử |
| Tự động hóa web | `puppeteer-core` điều khiển Chrome thật (script nằm ngoài repo) |

## 3. Kiểm thử tự động

| Lần | Phạm vi | Kết quả |
|---|---|---|
| Mobile | `flutter test` (gồm `charging_test` 16 ca, `operator_transit_test` 12, `manager_test` 18, `dispatcher_test` 27, `edit_order_test` 11, `password_and_evidence_test` 10) | 441 ca qua |
| Mobile | `flutter analyze` | Sạch, trừ 1 mục info có sẵn ở `test/session_test.dart:160` |
| Web | `tsc --noEmit` | Không lỗi |
| Mobile CI | `flutter pub get --enforce-lockfile` | Từng đỏ do `pubspec.lock` bị sinh lại bằng Flutter 3.47 (CI dùng 3.50). Đã trả lock về bản của `main` |

## 4. Mobile: thử trực tiếp trên emulator (backend thật)

### 4.1 Khách hàng
1. Đăng nhập, xem danh sách đơn và theo dõi đơn: đạt.
2. Tạo đơn (địa chỉ, trạm, ảnh gói hàng): đạt.
3. Sửa đơn đang chờ duyệt (điền sẵn, giữ ảnh): đạt.
4. Xem bằng chứng giao hàng: đạt.
5. Đổi mật khẩu: đạt (đã khôi phục mật khẩu).
6. Thông báo, trợ lý AI, hồ sơ: đạt.

### 4.2 Điều phối viên
1. Duyệt, từ chối, xếp lịch (chọn khung giờ từ `/v1/stations/{id}/availability`): đạt.
2. Đánh dấu giao thất bại, cho hoàn kiện: đạt.
3. **Giao lại: bị chặn 412** trên đơn mẫu (xem mục 7, lỗi dữ liệu mẫu).

### 4.3 Nhân viên trạm
1. Nhận kiện tại trạm gửi: đạt. Sau khi nhận kiện đơn chuyển sang "Đang chuẩn bị" (đã sửa thông báo 412 gây hiểu lầm).
2. Nhận kiện hoàn: đạt.
3. Xác nhận giao bằng OTP: đạt. OTP sai trả 422 và hiện đúng thông báo.
4. Xác nhận khi mất mạng (hàng đợi ngoại tuyến): đạt.
5. Xuất phát / Drone đến: đạt.
6. **Thiết bị sạc và drone** (mục Trạm): danh sách 4 trạm Online; lưới 8 thiết bị; **Cho drone rời A-03 trả 200**, drone về danh sách đỗ; bảng điều phối hiện kế hoạch thật.
7. Thanh tab đơn (Chờ nhận, Đang giao, Chờ giao, Thất bại): chữ bị co nhỏ, đã đổi sang cuộn ngang, cỡ chữ 14. **Chưa xác nhận lại trên emulator**.

### 4.4 Quản lý hậu cần
1. Ba tab thống kê (tổng quan, theo ngày, tải trạm), audit log: đạt.
2. Phân tích AI: đạt (nhãn MOCK khi chạy giả lập).

## 5. Web: quét màn hình tự động bằng Chrome

Đăng nhập từng vai trò, mở từng màn, ghi lỗi console, lỗi JavaScript và API trả 4xx/5xx.

| Vai trò | Màn đã mở | Kết quả |
|---|---|---|
| Khách hàng | Trang chủ, đơn, tạo đơn, địa chỉ, trạm, trợ lý, hồ sơ | Không lỗi |
| Điều phối viên | Yêu cầu, lịch, thất bại, điều phối drone, giám sát trạm, đơn | Không lỗi |
| Nhân viên trạm | Kiện hàng, khung giờ, giám sát trạm, trạm, đơn | Không lỗi |
| Quản lý hậu cần | Dashboard, thống kê, hiệu suất, AI, giám sát trạm, audit log, điều phối drone | Không lỗi |
| Quản trị viên | Tài khoản, vai trò, cấu hình, audit log | Không lỗi |

Phân quyền đúng: điều phối viên vào `/assistant` và quản lý vào `/customers` đều bị đưa về trang chủ.

## 6. Web: lỗi giao diện phát hiện và sửa

Nhánh `fix/web-ui-alignment` (commit `7fb3276`, chỉ sửa `web/src/index.css`).

| Lỗi | Cách sửa | Trạng thái |
|---|---|---|
| Ô chọn Trạng thái, Sắp xếp dùng kiểu mặc định, thấp hơn ô nhập | Đồng bộ chiều cao, viền, bo góc | Đã sửa |
| Nút "Tìm kiếm" dính ô "Trạm" | Thêm khoảng cách | Đã sửa |
| Nhãn "Hoạt động" bị ngắt hai dòng | `white-space: nowrap` | Đã sửa |
| Nút "Áp dụng" ở Dashboard không đồng bộ | Chuẩn hóa nút | Đã sửa |
| Lần sửa đầu làm toolbar Quản lý tài khoản xếp dọc | Giới hạn luật ô chọn trong form khách hàng | Đã sửa (phát hiện qua ảnh chụp) |
| Cột Họ tên, Vai trò xuống dòng; chú thích Dashboard sát thẻ; tiêu đề Giám sát trạm thấp hơn | | **Chưa sửa** |

Mới chụp lại 3 trong 35 màn sau khi sửa, các màn còn lại chưa kiểm tra lại.

## 7. Luồng demo tự động có xem trực tiếp (web, Chrome hiện hình)

Kịch bản: khách tạo đơn, điều phối viên duyệt, khách theo dõi, quản lý xem Dashboard.

| Bước | Kết quả |
|---|---|
| 1. Khách tạo đơn Bến Thành đến Chợ Lớn, "Hộp thuốc cho bà ngoại", 1,2 kg, 20x15x10 cm, kèm ảnh | Đạt, tạo đơn `c41548ad-fcbd-48e8-abab-b1dca3b41179` |
| 2. Điều phối viên bấm Duyệt đơn | **Lần 1 lỗi**: script bấm nhầm nút xác nhận, banner báo "đã duyệt" nhưng server vẫn **PENDING** (phát hiện nhờ kiểm tra lại bằng API). Sửa script (nút thật là "Xác nhận duyệt"). **Lần 2 đạt**: server trả **APPROVED** |
| 3. Khách theo dõi đơn | Lần 1 chạy hết. Lần 2 dừng với lỗi `detached Frame` của trình duyệt, **chưa chạy lại** |
| 4. Quản lý xem Dashboard | Lần 1 chạy hết. Lần 2 chưa chạy tới |

Dữ liệu demo được thêm 1 đơn Đã duyệt (`c41548ad`).

## 8. Lỗi và hạn chế đã biết

| Vấn đề | Ảnh hưởng |
|---|---|
| Seeder dữ liệu mẫu tạo đơn giữa vòng đời với lịch sử và version lệch | Đơn mẫu như 846F31BC, AE86F09C, 04501B30, 037B5AB1 bị 412 khi thao tác |
| `application-sqlserver.yml` ghi cứng mật khẩu DB | Rủi ro bảo mật, cần chuyển sang biến môi trường |
| Geocoding trả 503 khi máy không có Internet | Tạo đơn và địa chỉ thất bại nếu không có GeoStub |
| Số liệu sạc là giả lập (`source=SIMULATED`) | Giao diện đã ghi rõ |
| Chưa có API bay/telemetry (`/v1/orders/{id}/flight`) | Mobile dùng dữ liệu mẫu có nhãn Demo |
| Chưa có API operator báo sự cố | Chưa làm được màn báo sự cố |
| Khách chưa hiển thị được mã QR nhận hàng (chưa thêm `qr_flutter`) | Quét QR chưa thử đầu cuối |

## 9. Chưa kiểm chứng

- Bật, tắt bảo trì thiết bị sạc và phân công drone thành công trên máy thật (chỉ có test tự động).
- Quét QR nhận hàng đầu cuối.
- Giao lại đơn (bị 412 do dữ liệu mẫu).
- Hiển thị lại thanh tab nhân viên trạm sau khi đổi sang cuộn ngang.
- Bước 3 và 4 của luồng demo web ở lần chạy sau khi sửa.
