# Lịch trình demo chức năng SmartDroneDelivery

Thời lượng khoảng **30 phút**. Mỗi phần gồm thao tác đúng và các tình huống lỗi kèm thông báo hệ thống hiện ra.

> Câu trong ngoặc kép ở cột **Hệ thống hiện** được lấy từ mã nguồn, chưa bấm thử từng tình huống trên màn hình.
> **Hãy chạy thử một lượt trước ngày demo.**
>
> Kịch bản riêng cho phần điều phối và AI: [kich-ban-demo-dieu-phoi.md](kich-ban-demo-dieu-phoi.md).

## 0. Chuẩn bị (trước 30 phút)

- [ ] Backend chạy với profile `sqlserver,demo,wards`: `mvn spring-boot:run "-Dspring-boot.run.profiles=sqlserver,demo,wards"` trong thư mục `backend`.
- [ ] Web chạy ở http://localhost:5173.
- [ ] MinIO đang chạy (cần cho ảnh gói hàng và ảnh giao hàng).
- [ ] AI sẵn sàng (Ollama hoặc Gemini). Hỏi thử một câu để model nạp sẵn.
- [ ] Có Internet (nền bản đồ, tìm địa chỉ).
- [ ] Chuẩn bị 2 ảnh: một ảnh JPG/PNG nhỏ hơn 5 MB và một ảnh lớn hơn 5 MB.
- [ ] Mở 2 cửa sổ: cửa sổ thường và cửa sổ ẩn danh.
- [ ] Trang **Vùng cấm bay** đúng như muốn trình bày. **Không bấm "Nạp danh sách mặc định"** nếu không muốn cấm thêm nhiều phường.

Mật khẩu chung: `Demo@12345`

| Email | Vai trò |
|---|---|
| customer@demo.local | Khách hàng |
| dispatcher@demo.local | Điều phối viên |
| operator@demo.local | Nhân viên trạm |
| manager@demo.local | Quản lý hậu cần |
| admin@demo.local | Quản trị viên |

**Không đổi mật khẩu và không khóa các tài khoản demo.** Khi demo khóa tài khoản, dùng tài khoản mới tạo ở phần 2.

## Lịch trình

| Phần | Thời gian | Nội dung | Vai trò |
|---|---|---|---|
| 1 | 0–3' | Đăng ký, đăng nhập, phân quyền | Khách |
| 2 | 3–6' | Quản trị tài khoản, nhật ký | Admin |
| 3 | 6–11' | Địa chỉ, tạo đơn, gói hàng | Khách |
| 4 | 11–15' | Duyệt và lên lịch | Điều phối |
| 5 | 15–20' | Nhận kiện, bay, xác nhận giao | Trạm |
| 6 | 20–23' | Giao thất bại, hoàn hàng, sự cố | Khách, Điều phối, Trạm |
| 7 | 23–26' | Trạm và vùng cấm bay | Quản lý |
| 8 | 26–28' | Dashboard, báo cáo | Quản lý |
| 9 | 28–30' | AI, app mobile | Khách, Quản lý |

---

## 1. Đăng ký, đăng nhập, phân quyền (3 phút)

**Thao tác đúng**
1. Bấm **Đăng ký**, tạo một khách hàng mới.
2. Đăng xuất, đăng nhập lại bằng `customer@demo.local`.
3. Mở **Hồ sơ** để xem thông tin.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Đăng nhập, để trống email | "Vui lòng nhập email" |
| Để trống mật khẩu | "Vui lòng nhập mật khẩu" |
| Sai mật khẩu | "Email hoặc mật khẩu không đúng" |
| Đăng ký bằng email đã có | "Email đã được đăng ký" |
| Email sai dạng (`abc@`) | "Email không đúng định dạng" |
| Mật khẩu chỉ có chữ | "Mật khẩu phải có ít nhất 1 chữ cái và 1 chữ số" |
| Nhập lại mật khẩu khác | "Mật khẩu nhập lại không khớp" |
| Khách gõ thẳng địa chỉ `/dashboard` | Bị đưa về trang chủ, không xem được |

## 2. Quản trị tài khoản (3 phút) — `admin@demo.local`

**Thao tác đúng**
1. **Tài khoản** → **Thêm tài khoản**, tạo một nhân viên thử.
2. **Khóa** tài khoản vừa tạo, rồi thử đăng nhập bằng nó ở cửa sổ ẩn danh.
3. **Mở khóa** lại.
4. Xem **Vai trò và quyền**, **Cấu hình**, **Nhật ký hệ thống** (có dòng "Tạo tài khoản" vừa làm).

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Đăng nhập bằng tài khoản bị khóa | "Tài khoản đã bị khóa" |
| Tạo tài khoản trùng email | "Email đã được đăng ký" |
| Mật khẩu ngắn hơn 8 ký tự | "Mật khẩu dài từ 8 đến 72 ký tự" |
| Số điện thoại sai | "Số điện thoại không hợp lệ" |
| Admin tự khóa mình | "Không được tự thay đổi vai trò hoặc khóa tài khoản của mình" |
| Sửa quyền của vai trò quản trị | "Quyền của vai trò quản trị viên được khóa, không thể thay đổi" |

## 3. Địa chỉ và tạo đơn (5 phút) — `customer@demo.local`

**Thao tác đúng**
1. **Địa chỉ** → **Thêm địa chỉ mới**.
2. **Tạo đơn** theo 3 bước: **Địa chỉ** → **Gói hàng** → **Xác nhận**.
3. Chọn *Tự mang đến trạm* hoặc *Nhân viên đến lấy*, thêm ảnh gói hàng.
4. Bấm **Xác nhận và gửi yêu cầu**. Đơn ở trạng thái **Chờ duyệt**.
5. Sửa đơn (**Xác nhận lưu thay đổi**). Tạo thêm một đơn nhỏ rồi **Hủy đơn**.

**Giới hạn gói hàng:** tối đa 5 kg, mỗi cạnh tối đa 50 cm, tối đa 3 ảnh, mỗi ảnh tối đa 5 MB.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Bỏ trống mục bắt buộc rồi bấm Tiếp tục | "Vui lòng kiểm tra lại các mục báo lỗi." |
| Số điện thoại người nhận quá ngắn | "Số điện thoại gồm 9–15 chữ số, có thể bắt đầu bằng +" |
| Người nhận trùng địa chỉ người gửi | "Người nhận phải khác địa chỉ người gửi" |
| Trọng lượng 6 kg | "Trọng lượng tối đa 5 kg" |
| Một cạnh 60 cm | Báo cạnh đó "tối đa 50 cm" |
| Tải ảnh hơn 5 MB | "Ảnh tối đa 5 MB." |
| Địa chỉ vô nghĩa, không tìm được vị trí | "Không tìm thấy vị trí của địa chỉ này, vui lòng nhập địa chỉ đầy đủ và cụ thể hơn" |
| Tắt MinIO rồi thêm ảnh | "Kho lưu trữ tệp chưa sẵn sàng" |

## 4. Duyệt và lên lịch (4 phút) — `dispatcher@demo.local`

**Thao tác đúng**
1. **Đơn hàng** → chip *Chờ duyệt*, mở đơn vừa tạo.
2. Xem phương án điều phối, bấm **Duyệt đơn**.
3. Chip *Chờ lên lịch* → **Lên lịch**, chọn khung giờ.

**Quy tắc lịch:** khung 30 phút, sớm nhất sau hiện tại 30 phút, xa nhất 7 ngày.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| **Từ chối đơn** mà không ghi lý do | "Vui lòng nhập lý do từ chối" hoặc "Lý do từ chối phải có 1–500 ký tự" |
| Chọn trạm gửi trùng trạm nhận | "Trạm gửi và trạm nhận phải khác nhau" |
| Chọn khung giờ đã kín | "Khung giờ này đã đủ chỗ tại trạm, vui lòng chọn khung giờ khác" |
| Lên lịch ở trạm đang ngừng hoạt động | "Trạm hiện không hoạt động nên không thể lên lịch" |
| Phương án đắt hơn giá đã báo | "Giá mới cao hơn báo giá ban đầu; cần khách hàng xác nhận" |
| Mở cùng một đơn ở 2 tab, duyệt ở tab 1 rồi thao tác ở tab 2 | "Đơn hàng vừa được cập nhật bởi người khác, vui lòng tải lại" |

## 5. Nhận kiện, bay, xác nhận giao (5 phút) — `operator@demo.local`

**Thao tác đúng**
1. **Tiếp nhận kiện** → mở đơn → **Nhận kiện** → **Xác nhận nhận kiện**.
2. Vào **Chuyến bay** → **Khởi hành**, sau đó **Đã đến trạm**. (Đơn có thể chờ tối đa 10 phút để ghép chuyến.)
3. Mở đơn chờ nhận → **Xác nhận giao**: nhập 4 số cuối điện thoại người nhận, tải ảnh, bấm **Xác nhận đã giao**.
4. Sang cửa sổ khách: đơn đã **Đã giao**.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Nhận kiện của đơn chưa lên lịch | "Chỉ nhận kiện của đơn đã lên lịch" |
| Nhập chưa đủ 4 số | "Nhập đúng 4 số cuối điện thoại người nhận" |
| Nhập sai 4 số cuối | "4 số cuối điện thoại không khớp người nhận trên đơn. Kiểm tra lại giấy tờ người nhận." |
| Kho ảnh ngừng khi xác nhận | "Kho lưu ảnh chưa sẵn sàng nên chưa xác nhận được. Hãy thử lại sau." |
| Xác nhận ở tab cũ sau khi đơn đã đổi | "Đơn vừa được cập nhật ở nơi khác. Hãy tải lại đơn rồi thử lại." |

## 6. Giao thất bại, hoàn hàng, sự cố (3 phút)

Chuẩn bị sẵn một đơn đang giao hoặc chờ nhận.

**Thao tác đúng**
1. Khách: mở đơn → **Báo sự cố**, mô tả sự cố.
2. Điều phối: **Báo giao thất bại**, chọn lý do.
3. Lên lịch giao lại, hoặc **Hoàn hàng về trạm gửi**.
4. Trạm gửi: **Xác nhận đã nhận hàng hoàn**.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Báo sự cố, không mô tả | "Hãy mô tả sự cố." |
| Báo thất bại, không chọn lý do | "Vui lòng chọn lý do thất bại" |
| Chọn lý do "khác", không ghi chú | "Lý do khác phải kèm ghi chú" |
| Hoàn hàng, không ghi lý do | "Vui lòng nhập lý do hoàn hàng" |
| Giao lại quá 3 lần | "Đơn đã hết số lần giao lại cho phép, hãy chuyển sang hoàn hàng" |

## 7. Trạm và vùng cấm bay (3 phút) — `manager@demo.local`

**Thao tác đúng**
1. **Danh sách trạm** → **Thêm trạm**, chọn vị trí trên bản đồ.
2. **Giám sát trạm**: xem tình trạng, đổi trạng thái một trạm.
3. **Vùng cấm bay** → **Thử đường bay** giữa hai trạm để thấy bay vòng.
4. Bật cấm bay **một** phường, xem hộp xác nhận liệt kê đơn bị ảnh hưởng, rồi bấm **Hủy**.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Thêm trạm không chọn vị trí | "Cần chọn vị trí trạm trên bản đồ" |
| Đặt trạm trong phường đang cấm | "Không thể đặt trạm trong vùng cấm bay <tên phường>" |
| Thử đường bay, chọn cùng một trạm | "Chọn hai trạm khác nhau." |
| Thử đường bay tới trạm trong vùng cấm | Trạng thái **BLOCKED**, "<tên trạm> nằm trong vùng cấm bay <tên phường>, không dùng được để gửi hoặc nhận bằng drone" |
| Đường vòng quá dài | "Đường vòng quá dài (… km so với … km đường thẳng)" |

## 8. Dashboard và báo cáo (2 phút) — `manager@demo.local`

**Thao tác đúng**
1. **Tổng quan**: số liệu đơn, bấm **Tháng này**.
2. **Báo cáo** → **Xem báo cáo** → **Xuất Excel**, **Xuất PDF**.
3. **Hiệu suất**, **Nhật ký hệ thống**.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Dashboard thiếu một ngày | "Vui lòng chọn đủ Từ ngày và Đến ngày." |
| Từ ngày sau Đến ngày | "Từ ngày không được sau Đến ngày." |
| Phân tích AI thiếu ngày | "Hãy chọn đủ ngày bắt đầu và kết thúc." |

## 9. AI và app mobile (2 phút)

**Thao tác đúng**
1. Khách: **Trợ lý AI**, hỏi "Gói hàng được nặng tối đa bao nhiêu?".
2. Khách: mở một đơn đang giao, xem **ETA**, bấm **Tạo tóm tắt**.
3. Quản lý: **Phân tích vận hành** bằng AI.
4. App mobile: đăng nhập khách hàng, xem đơn và bản đồ theo dõi.

Model chạy cục bộ loại nhỏ có thể trả lời sai. Nên hỏi câu về quy định chung và **đã thử trước**.

**Tình huống lỗi**

| Thao tác gây lỗi | Hệ thống hiện |
|---|---|
| Tắt Ollama rồi hỏi | "Dịch vụ AI tạm thời không khả dụng, vui lòng thử lại sau" (hoặc câu báo lỗi máy chủ của giao diện) |
| AI trả lời quá chậm | "Dịch vụ AI phản hồi quá chậm…" hoặc "Không kết nối được máy chủ hoặc chờ quá lâu. Kiểm tra mạng và thử lại." |
| Gửi hơn 5 câu trong 1 phút | "Bạn gửi yêu cầu AI quá nhanh, vui lòng thử lại sau" |
| Hỏi khi câu trước chưa xong | "Hội thoại đang xử lý. Vui lòng chờ phản hồi." |
| Xem ETA của đơn chờ duyệt | "Trạng thái hiện tại của đơn không áp dụng ước tính thời gian giao." |

---

## Sự cố trong lúc demo

| Sự cố | Cách xử lý |
|---|---|
| Web báo không kết nối được máy chủ | Kiểm tra backend còn chạy ở cổng 5000 |
| Bản đồ trắng | Mất Internet, trình bày bằng danh sách |
| Trang khách vẫn hiện vùng cấm cũ | Đợi 5 phút rồi tải lại trang |
| "Phiên đăng nhập đã hết hạn" | Đăng nhập lại |
| "Lỗi hệ thống, vui lòng thử lại sau" | Thử lại một lần, rồi chuyển sang đơn dự phòng |

**Nên chuẩn bị sẵn đơn dự phòng** ở từng trạng thái (chờ duyệt, chờ lên lịch, đang giao, chờ nhận, thất bại) để không phải chờ khi một bước bị kẹt.

## Không đưa vào demo

- Trang quản lý khách hàng cho điều phối viên: mới có API, chưa có giao diện.
- Quản lý API key: chỉ thao tác được qua Swagger.
