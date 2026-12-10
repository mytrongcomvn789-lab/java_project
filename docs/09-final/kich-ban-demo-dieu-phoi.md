# Kịch bản demo: Trợ lý điều phối

Thời lượng khoảng 7 phút. Cần **2 cửa sổ trình duyệt**: một cửa sổ thường cho điều phối viên, một cửa sổ ẩn danh cho khách hàng.

**Thông điệp chính:** hệ thống tự so sánh các phương án bay và đề xuất phương án tốt nhất, AI cho ý kiến thêm, con người quyết định.

Tài khoản: `dispatcher@demo.local` và `customer@demo.local`, mật khẩu ở [dev-demo-data.md](../08-deployment/dev-demo-data.md).

## Chuẩn bị (làm trước 30 phút)

- [ ] Backend chạy với profile `sqlserver,demo,wards`. Trang **Danh sách trạm** phải có đủ trạm (120 trạm); nếu chỉ có 4 trạm thì
      thiếu profile `wards` và sẽ ra rất ít phương án.
- [ ] File `.env` có `SMARTDRONE_AI_PROVIDER=OLLAMA`. Ollama đang chạy: mở http://localhost:11434 thấy `Ollama is running`.
- [ ] Có Internet, vì nền bản đồ và tìm địa chỉ cần mạng.
- [ ] Dùng tài khoản khách tạo sẵn 2 đơn bên dưới, **không duyệt**. Chọn cách gửi **Nhân viên đến lấy**.

| Đơn | Nơi lấy hàng | Nơi giao | Để trình bày |
|---|---|---|---|
| 1 | gần **Trạm Chợ Quán** | gần **Trạm Long Trường 1** | Bay vòng vùng cấm, so sánh giá với thời gian |
| 2 | gần **Trạm Khánh Hội** | gần **Trạm Tân Hưng** | Đơn gần, dùng khi tắt AI |

- [ ] Mở thử từng đơn bằng tài khoản điều phối viên, ghi lại số thật trên màn hình. Giá và giờ thay đổi theo địa chỉ và lúc chạy,
      **đừng học thuộc số trong file này**.
- [ ] Bấm **Hỏi ý kiến AI** một lần để Ollama nạp sẵn model. Model được giữ 10 phút, nên bấm lại ngay trước khi trình bày.
- [ ] Mỗi phút hỏi AI tối đa 5 lần; mỗi ngày mỗi tài khoản hỏi được khoảng 25 lần. Đừng bấm thử quá nhiều.

## Trình diễn

### 1. Đặt vấn đề (30 giây)

> "Một đơn có nhiều cặp trạm gửi và nhận để chọn. Trước đây điều phối viên phải tự đoán cặp nào nhanh, cặp nào rẻ, có vướng vùng cấm
> bay không. Giờ hệ thống tính sẵn."

### 2. Bảng phương án (2 phút)

1. Vào **Đơn hàng**, mở **đơn 1**, bấm **Duyệt đơn**.
2. Chỉ vào bảng **Phương án điều phối**, bấm **Xem thêm** để thấy các phương án còn lại.

> "Hệ thống lấy 3 trạm gần nhất ở mỗi đầu, so tối đa 9 cặp, bỏ trạm quá xa và cặp bay ngược chiều. Ưu tiên giao sớm, rồi giá thấp, đường bộ ngắn, trạm ít tải. Nhãn 'Bay vòng
> vùng cấm' nghĩa là đường thẳng không bay được nên phải đi vòng."

3. Nếu có phương án nhãn **Cần khách đồng ý giá**, bấm vào, chỉ nút đổi thành **Gửi giá mới cho khách**. Chưa bấm nút đó.

> "Phương án này đắt hơn giá đã báo, nên hệ thống không cho duyệt ngay mà phải hỏi khách."

### 3. Đường bay trên bản đồ (1 phút)

1. Bấm lần lượt phương án **A** rồi **D**, kéo xuống bản đồ.

> "Chọn phương án nào, bản đồ vẽ đường bay của phương án đó. Vùng đỏ là vùng cấm bay, đường bay tự né."

### 4. Hỏi ý kiến AI (1 phút 30 giây)

1. Bấm **Hỏi ý kiến AI**, đợi vài giây.
2. Đọc lý do và phần **Điểm cần cân nhắc** trên màn hình.

> "AI chạy ngay trên máy này bằng Ollama, không gửi dữ liệu ra ngoài. AI chọn phương án và chọn lý do, còn con số do hệ thống
> tính nên không sai được do AI bịa. AI có nghĩ khác thì cũng chỉ là ý kiến, điều phối viên mới là người quyết định."

AI thường đồng ý với A. Nếu hiện **Ý kiến khác của AI** thì càng tốt, đọc luôn. **Đừng hứa trước là AI sẽ nghĩ khác.**

### 5. Tắt AI, hệ thống vẫn chạy (1 phút)

1. Thoát Ollama: chuột phải biểu tượng Ollama ở góc phải thanh taskbar, chọn **Quit Ollama**.
2. Mở **đơn 2**, bấm **Duyệt đơn**. Bảng phương án vẫn hiện.
3. Bấm **Hỏi ý kiến AI**. Lời giải thích vẫn có, kèm nhãn **Dự phòng (không dùng AI)**.

> "AI hỏng thì việc điều phối không dừng lại, vì phần tính toán không phụ thuộc AI."

### 6. Duyệt đơn (1 phút)

1. Vẫn ở đơn 2, bấm phương án **A**, bấm **Xác nhận duyệt**. Nếu A cần khách đồng ý giá thì chọn phương án khác không có nhãn đó.
2. Sang cửa sổ khách hàng, mở đơn 2 để thấy trạng thái đã đổi.

> "Lúc duyệt, hệ thống kiểm tra lại vùng cấm bay và giá một lần nữa, không tin kết quả cũ."

## Nếu gặp sự cố

| Sự cố | Xử lý |
|---|---|
| Chỉ có 1 hoặc 2 phương án | Đơn đang là **Tự mang đến trạm**, hoặc thiếu trạm. Chuyển sang đơn kia |
| Báo "Không có cặp trạm hợp lý" | Hai địa chỉ quá gần nhau hoặc thiếu trạm. Chuyển sang đơn kia |
| AI báo quá hạn, hiện nhãn Dự phòng | Nói: "đây là cơ chế dự phòng", rồi chuyển thẳng sang bước 5 |
| Báo vượt giới hạn dùng AI | Đợi 1 phút rồi hỏi lại. Nếu hết hạn mức ngày thì bỏ qua bước 4 |
| Báo "ngang nhau, không cần hỏi AI" | Đúng thiết kế: các phương án không hơn kém nhau. Chuyển sang đơn khác |
| Nền bản đồ trắng | Mất mạng. Nói bằng bảng phương án, bỏ bước 3 |
| Không mở được Ollama lại sau bước 5 | Không cần nữa, bước 6 không dùng AI |

## Câu hỏi thầy có thể hỏi

**AI có quyền quyết định không?**
Không. Thuật toán đề xuất, AI cho ý kiến, điều phối viên bấm duyệt. AI không gọi được chức năng duyệt đơn.

**Sao không để AI chọn luôn?**
Nhóm đã thử: model nhỏ chạy trên máy cá nhân có lúc nói ngược, đắt hơn mà nói rẻ hơn. Phần tính toán cần chính xác nên để thuật
toán làm. AI chọn lý do trong các câu đã được kiểm chứng.

**Làm sao biết AI không bịa?**
Backend kiểm tra câu trả lời: phương án phải có thật, lý do phải nằm trong danh sách và phải ủng hộ phương án đã chọn. Sai thì bỏ.
Nhóm thử 30 lần trên 6 tuyến, cả 30 lần đều qua kiểm tra.

**Giờ giao có chính xác không?**
Là ước tính. Đường bộ đang tính theo đường thẳng ở 20 km/h, chưa tính sông, cầu và kẹt xe. Hướng phát triển là dùng dịch vụ chỉ đường
thật.

**Nhiều đơn cùng lúc thì sao?**
Mỗi trạm có sức chứa theo khung giờ. Trạm kín thì hệ thống đẩy sang khung giờ sau hoặc trạm khác, và lúc lên lịch có khóa để hai
người không giành cùng một chỗ. Nhóm **chưa đo tải** với số lượng lớn.

**Đường bay tránh vùng cấm tính thế nào?**
Dựng đồ thị các điểm nhìn thấy nhau quanh vùng cấm, rồi tìm đường ngắn nhất bằng thuật toán Dijkstra.
