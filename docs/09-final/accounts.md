# Tài khoản sử dụng hệ thống SmartDrone

Tài liệu này liệt kê các tài khoản dùng để chạy thử và demo hệ thống, cùng việc mỗi vai trò làm được.

> Đây là tài khoản **demo**, mật khẩu công khai. Chỉ dùng ở máy dev hoặc buổi demo, **không dùng ở môi trường thật**.

## 1. Đường dẫn

| Thành phần | Địa chỉ mặc định (Docker) |
|---|---|
| Web | http://localhost:5173 |
| API | http://localhost:5000/api |
| Swagger | http://localhost:5000/api/swagger-ui.html |

Cổng có thể khác trên máy bạn nếu đã đổi trong file `.env` (xem `.env.example`).

## 2. Tài khoản demo

Mật khẩu chung cho mọi tài khoản: **`Demo@12345`**

| Email | Vai trò | Tên hiển thị | Trạm được phân công |
|---|---|---|---|
| customer@demo.local | Khách hàng | Nguyễn Văn An | (không áp dụng) |
| dispatcher@demo.local | Điều phối viên | Trần Thị Bình | Tất cả trạm |
| operator@demo.local | Nhân viên trạm | Lê Minh Châu | Tất cả trạm |
| manager@demo.local | Quản lý hậu cần | Phạm Quốc Dũng | Tất cả trạm |
| admin@demo.local | Quản trị viên | Hoàng Thu Hà | (không áp dụng) |

Các tài khoản này do `DemoDataSeeder` tự tạo khi backend chạy với profile `demo` (Docker đã bật sẵn).
Chạy lại nhiều lần không bị trùng; tài khoản đã có thì giữ nguyên.

## 3. Mỗi vai trò làm gì

### Khách hàng (`customer@demo.local`)
- Trang chủ: theo dõi đơn đang giao trên bản đồ, tạo đơn nhanh, xem đơn gần đây.
- **Đơn hàng**: tạo đơn 3 bước; chọn *Tự mang đến trạm* (chọn trạm, ưu tiên trạm gần nhất) hoặc *Nhân viên đến lấy*.
- Sửa hoặc hủy đơn khi còn *Chờ duyệt*.
- Khách hàng là **người gửi**: khi kiện tới trạm nhận chỉ theo dõi, đơn tự sang *Đã giao* khi nhân viên trạm trao kiện cho người nhận.
  Có vấn đề (người nhận không đến, sai thông tin...) thì bấm **Báo sự cố**.
- Quản lí địa chỉ, Trợ lý AI.

### Điều phối viên (`dispatcher@demo.local`)
- Đăng nhập vào thẳng **Đơn hàng** (số trên menu là số đơn chờ duyệt); lọc bằng chip *Chờ duyệt / Chờ lên lịch / Thất bại*.
- Duyệt hoặc từ chối đơn, lên lịch giao, xử lý đơn thất bại (giao lại hoặc hoàn hàng), ngay trong cửa sổ đơn.
- Điều phối drone, giám sát trạm.

### Nhân viên trạm (`operator@demo.local`)
- Đăng nhập vào thẳng **Tiếp nhận kiện** (số trên menu là số kiện chờ nhận).
- Xác nhận khởi hành và đến trạm của **Chuyến bay**, xem **Đơn tại trạm**.
- Ở trạm nhận: trao kiện cho người nhận rồi bấm **Xác nhận giao**, nhập 4 số cuối điện thoại người nhận và tải ảnh lúc trao kiện. Đơn tự sang *Đã giao*.
- **Trạm của tôi**: giám sát trạm, tình trạng sẵn sàng, thiết bị sạc.

### Quản lý hậu cần (`manager@demo.local`)
- Đăng nhập vào thẳng **Tổng quan** (Dashboard).
- Báo cáo, hiệu suất, phân tích vận hành bằng AI, nhật ký hệ thống.
- Quản lý trạm, giám sát trạm, điều phối drone, xem toàn bộ đơn.

### Quản trị viên (`admin@demo.local`)
- Quản lý tài khoản (tạo, khóa/mở khóa, đổi vai trò), vai trò và quyền, cấu hình hệ thống, nhật ký hệ thống.

## 4. Tạo thêm tài khoản

- **Khách hàng**: tự đăng ký ở trang *Đăng ký* của web.
- **Nhân viên** (điều phối, nhân viên trạm, quản lý, quản trị): đăng nhập `admin@demo.local` → *Tài khoản* → tạo mới và chọn vai trò.
- Nhân viên mới cần được phân công trạm mới thấy đơn của trạm đó. Hiện chưa có màn hình phân công,
  hãy chạy `backend/scripts/5.2-assign-staff-to-stations.sql`.

## 5. Kịch bản demo gợi ý

1. `customer@demo.local`: tạo đơn mới (chọn *Tự mang đến trạm*).
2. `dispatcher@demo.local`: vào *Đơn hàng* → chip *Chờ duyệt*, duyệt đơn rồi lên lịch giao.
3. `operator@demo.local`: *Tiếp nhận kiện*, rồi trong *Chuyến bay* xác nhận khởi hành và xác nhận đến trạm.
4. `operator@demo.local`: mở đơn *Chờ nhận* → **Xác nhận giao**, nhập 4 số cuối SĐT người nhận + ảnh. Khách thấy đơn *Đã giao*.
5. Nếu khách **Báo sự cố**: `dispatcher@demo.local` xử lý ở *Đơn hàng* → chip *Thất bại*.
6. `manager@demo.local`: xem số liệu ở *Tổng quan* và *Báo cáo*.

## 6. Lưu ý

- Mỗi máy có DB riêng, nên đơn hàng mỗi máy một khác; tài khoản demo thì giống nhau.
- Mỗi người tự đổi mật khẩu được ở trang *Hồ sơ*. Với tài khoản demo, **đừng đổi** vì cả nhóm dùng chung:
  khởi động lại backend không đặt lại mật khẩu, và trang quản trị chưa có chức năng đặt lại mật khẩu.
  Lỡ đổi thì đổi lại về `Demo@12345` ở trang *Hồ sơ*.
