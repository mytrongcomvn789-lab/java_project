# Trợ lý điều phối

Khi điều phối viên mở một đơn chờ duyệt, hệ thống tính sẵn các cặp trạm gửi/nhận, xếp hạng và đề xuất một phương án.
Điều phối viên có thể hỏi thêm ý kiến AI. **Thuật toán chọn phương án đề xuất, AI chỉ cho ý kiến, con người quyết định.**

Kịch bản trình diễn: [kich-ban-demo-dieu-phoi.md](../09-final/kich-ban-demo-dieu-phoi.md).

## 1. API

| API | Quyền | Ghi chú |
|---|---|---|
| `GET /v1/orders/{id}/dispatch-options` | DISPATCHER | Danh sách phương án đã xếp hạng. Không gọi AI |
| `POST /v1/ai/orders/{id}/dispatch-advice` | DISPATCHER | Ý kiến AI, kèm bảng phương án tính lại đúng lúc hỏi. Không có body |

Cả hai chỉ đọc, không đổi đơn. Lỗi: `403` sai vai trò, `404` đơn ngoài phạm vi trạm hoặc không tồn tại, `409` đơn không
còn chờ duyệt. API AI có thêm `429` khi vượt hạn mức hoặc AI đang bận. Việc duyệt vẫn qua `POST /v1/orders/{id}/approve`, và lúc
duyệt hệ thống kiểm tra lại trạm, vùng cấm bay và giá; lúc lên lịch kiểm tra lại chỗ trống.

Các trường chính của một phương án:

| Trường | Ý nghĩa |
|---|---|
| `label` | `A`, `B`, `C`…; `A` là phương án đề xuất |
| `pickupDistanceKm`, `dropoffDistanceKm` | Đường chim bay từ nơi lấy hàng tới trạm gửi, từ trạm nhận tới người nhận |
| `flightKm`, `flightMinutes`, `detour` | Đường bay đã tránh vùng cấm; `detour=true` là phải bay vòng |
| `groundToPickupMinutes`, `groundFromDropoffMinutes` | Thời gian đi đường bộ ở hai đầu |
| `slotStart`, `estimatedDeliveryAt` | Khung giờ trống sớm nhất và giờ giao dự kiến |
| `price`, `priceChange`, `needsCustomerConsent` | Giá, chênh lệch so với giá đã báo, có cần khách đồng ý không; `null` với đơn cũ chưa có giá |
| `loadPercent` | Tải của trạm bận hơn trong khung giờ đó, chưa tính đơn này |
| `current` | Cặp trạm đơn đang có |

`rejected` liệt kê các cặp bị loại kèm lý do (đi ngược chiều, vùng cấm bay, hết khung giờ, trạm chưa có tọa độ).

## 2. Cách tính

**Chọn trạm để so sánh.** Lấy 3 trạm đang hoạt động gần nhất ở mỗi đầu, tối đa 9 cặp; trạm xa hơn trạm gần nhất quá 2 km
thì bỏ, vì phí chỉ tính quãng bay nên trạm xa trông rẻ hơn thực tế. Riêng đơn khách **tự mang kiện tới
trạm** thì giữ nguyên trạm gửi đã báo cho khách, chỉ so trạm nhận.

**Loại** cặp trạm đi ngược chiều: trạm gửi phải gần người gửi hơn trạm nhận (bỏ qua nếu khách tự mang tới trạm), trạm nhận
phải gần người nhận hơn trạm gửi. Nếu mọi cặp đều bị loại thì giao diện báo không có cặp trạm hợp lý.
Cặp chọn sẵn của đơn không nằm trong các phương án thì giao diện tự chuyển sang A và báo cho điều phối viên.

**Loại** cặp trạm không có đường bay hợp lệ hoặc không còn khung giờ trống.

**Giờ giao dự kiến** = đầu khung giờ trống sớm nhất ở cả hai trạm + thời gian bay + thời gian chờ trạm + đường bộ từ trạm
nhận tới người nhận. Kiện phải tới trạm gửi trước khi khung giờ bắt đầu; nếu nhân viên tới nhà lấy hàng thì tính cả lượt đi và
lượt về.

**Xếp hạng**, theo thứ tự:

1. Giao sớm hơn. So theo nấc 5 phút tính từ phương án sớm nhất; cùng nấc coi như giao cùng lúc.
2. Giá thấp hơn.
3. Đường bộ ở hai đầu ngắn hơn (tính cả lượt về khi nhân viên tới nhà lấy hàng).
4. Trạm ít tải hơn.

Giá tăng vẫn phải được khách đồng ý trước khi duyệt, quy tắc này không đổi.

## 3. AI làm gì

1. Hệ thống tính sẵn các câu so sánh, ví dụ `[ủng hộ B] B rẻ hơn A 15,000 VND`.
2. AI chọn một phương án và chọn câu nào là lý do, trả về `{"preferred": "B", "reasons": [2, 4]}`.
3. Backend kiểm tra: phương án có thật, số thứ tự có thật, và có ít nhất một câu thực sự ủng hộ phương án đã chọn. Không đạt
   thì bỏ câu trả lời của AI.
4. Câu chữ hiện ra do backend viết. Điểm bất lợi cũng do backend nêu, kể cả khi AI không nhắc.

**Vì sao không để AI tự viết?** Khi thử, `qwen2.5:3b` chép đúng con số nhưng có lúc nói ngược chiều: A đắt hơn 20.000đ mà viết
"thấp hơn 20.000đ". Kiểm tra con số không phát hiện được lỗi này.

AI chỉ được cân nhắc phương án chậm hơn A tối đa 30 phút. Dữ liệu gửi AI gồm giờ, giá, tải trạm và các câu so sánh; không có
tên khách, địa chỉ, tên trạm hay mã đơn.

Trường `mode` trong kết quả:

| `mode` | Nghĩa | Giao diện |
|---|---|---|
| `AI_VERIFIED` | AI trả lời và đã qua kiểm tra | "AI đồng ý với phương án A", hoặc "Ý kiến khác của AI" |
| `DETERMINISTIC_FALLBACK` | AI tắt, lỗi hoặc trả lời không đạt | "Vì sao hệ thống đề xuất phương án A", nhãn "Dự phòng (không dùng AI)" |
| `RULES` | Không có gì để hỏi AI (chỉ một phương án, các phương án ngang nhau, hoặc còn lại đều chậm hơn nhiều) | "Vì sao hệ thống đề xuất phương án A" |

Mỗi lần hỏi ghi một dòng `DISPATCH_ADVICE` vào `audit_logs`, gồm cặp trạm đề xuất và cặp AI chọn, để sau này so với cặp được
duyệt.

## 4. Giới hạn

- Đường bộ tính theo **đường thẳng với tốc độ giả định 20 km/h**, chưa tính sông, cầu hay kẹt xe. Hai trạm ở hai bên sông có thể
  bị coi là gần nhau hơn thực tế.
- Tốc độ bay và thời gian chờ trạm là giá trị demo (`app.eta.*`), chưa hiệu chuẩn.
- Chưa xét drone và pin; drone được phân công khi trạm nhận kiện.
- Khung giờ chỉ là dự kiến, chưa giữ chỗ. Chỗ được giữ khi lên lịch.
- AI ít khi chọn khác hệ thống: 30 lần thử trên bộ 120 trạm (6 tuyến, `qwen2.5:3b`, 10/12/2026) đều hợp lệ và đều chọn A.
- Mỗi lần hỏi AI tốn khoảng 700 token. Hạn mức mặc định là 5 lần/phút và 20.000 token/ngày cho mỗi tài khoản.

## 5. Mã nguồn

| Phần | File |
|---|---|
| Xếp hạng, chọn khung giờ | `application/advice/DispatchAdvicePlanner.java` |
| Tính phương án | `application/advice/DispatchAdviceService.java` |
| Câu so sánh, kiểm tra AI | `application/advice/DispatchExplanation.java` |
| Gọi AI, dự phòng, ghi nhật ký | `application/advice/DispatchExplanationService.java` |
| Giao diện | `web/src/features/orders/DispatchAdvicePanel.tsx` |
| Kiểm thử | `DispatchAdvicePlannerTest`, `DispatchExplanationTest`, `DispatchAdviceIntegrationTest` |
