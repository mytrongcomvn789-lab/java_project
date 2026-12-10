# Cấu hình AI Service (task 7.1)

Không có secret trong file này; chỉ tên biến và giá trị ví dụ giả.

## Biến môi trường

| Biến | Bắt buộc | Ý nghĩa |
|---|---|---|
| `SMARTDRONE_AI_GEMINI_API_KEY` | Chỉ khi dùng Gemini thật | Khóa Gemini API (lấy ở Google AI Studio). **Không** đặt vào `application*.yml`, `.env` commit, URL hay log. |
| `SMARTDRONE_AI_PROVIDER` | Không | `AUTO` (mặc định), `OLLAMA`, `GEMINI`, `MOCK`, `DISABLED` |
| `SMARTDRONE_AI_OLLAMA_BASE_URL` | Không | Địa chỉ Ollama khi chạy backend bằng `mvn`, mặc định `http://localhost:11434` |
| `SMARTDRONE_AI_OLLAMA_BASE_URL_DOCKER` | Không | Địa chỉ Ollama khi chạy backend bằng Docker, mặc định `http://host.docker.internal:11434` (Ollama trên máy thật) |
| `SMARTDRONE_AI_OLLAMA_MODEL` | Không | Model Ollama, mặc định `qwen2.5:3b`; phải `ollama pull` trước |

Các biến trên đặt trong file `.env` ở thư mục gốc là đủ: backend tự đọc `.env` khi khởi động.

Khóa này hoàn toàn tách biệt với API key 5.4 (khóa cấp cho hệ thống ngoài gọi vào `/v1/integration/**`).

## Thuộc tính `smartdrone.ai.*` (mặc định trong `application.yml`)

| Thuộc tính | Mặc định | Ghi chú |
|---|---|---|
| `provider` | `AUTO` | `AUTO` / `DISABLED` / `MOCK` / `GEMINI` / `OLLAMA`. AUTO: có khóa → Gemini; không khóa → Mock (chỉ profile dev/test/h2/demo) hoặc Disabled. AUTO **không** tự chọn Ollama, để máy chưa cài Ollama không bị ảnh hưởng |
| `fallback-enabled` | `false` | `true`: provider lỗi thì trả `degraded=true` thay vì lỗi 5xx |
| `send-personal-data` | `false` | Giữ `false` với gói miễn phí |
| `gemini.model` | `gemini-3.5-flash-lite` | **Cần kiểm tra lại**: Google đổi tên/ngừng model thường xuyên (`gemini-2.5-flash-lite` đã bị ngừng cấp cho khóa mới, trả 404). Có thể ghi đè bằng biến `SMARTDRONE_AI_GEMINI_MODEL` |
| `gemini.base-url` / `api-version` | `https://generativelanguage.googleapis.com` / `v1beta` | |
| `gemini.connect-timeout` / `read-timeout` | `PT3S` / `PT15S` | |
| `gemini.max-retries` | `2` | Tối đa 2 |
| `ollama.base-url` / `model` | `http://localhost:11434` / `qwen2.5:3b` | Đổi bằng biến môi trường ở trên |
| `ollama.read-timeout` | `PT60S` | Model chạy trên máy chậm hơn cloud; lần đầu còn phải nạp model |
| `ollama.context-tokens` | `8192` | Mặc định của Ollama nhỏ hơn và **cắt bớt prompt mà không báo** |
| `ollama.keep-alive` | `PT10M` | Giữ model trong bộ nhớ sau câu hỏi cuối |
| `ollama.max-concurrent` / `queue-timeout` | `2` / `PT20S` | Tối đa 2 câu hỏi gửi Ollama cùng lúc, còn lại xếp hàng; chờ quá 20 giây thì trả `429 AI_RATE_LIMITED` (AI đang bận) |
| `rate-limit.per-user-per-minute` / `global-per-minute` | `5` / `10` | Ước lượng, đối chiếu AI Studio |
| `budget.user-tokens-per-day` / `global-tokens-per-day` | `20000` / `200000` | Ước lượng, đối chiếu AI Studio |

## Chạy

PowerShell:

```powershell
$env:SMARTDRONE_AI_GEMINI_API_KEY = "<khóa-của-bạn>"
cd backend
mvn spring-boot:run "-Dspring-boot.run.profiles=h2"
```

Không đặt biến: ở profile `h2` backend dùng Mock (kết quả có `mock=true`); ở profile khác `/v1/ai/**` trả `503 AI_NOT_CONFIGURED`.

Cảnh báo dữ liệu gói miễn phí: xem `docs/03-architecture/ai-service.md`, mục 6.

## Dùng Ollama (AI chạy trên máy, không cần khóa)

Ollama chạy model mã nguồn mở ngay trên máy: không cần khóa, không giới hạn lượt gọi, không cần Internet,
dữ liệu đơn hàng không rời khỏi máy. Đổi lại, model nhỏ trả lời chậm hơn và kém hơn Gemini một chút.

1. Cài Ollama cho Windows tại https://ollama.com/download. Sau khi cài, Ollama tự chạy nền ở cổng `11434`.
2. Tải model (khoảng 2 GB):

   ```powershell
   ollama pull qwen2.5:3b
   ```

3. Thêm vào file `.env` ở thư mục gốc:

   ```
   SMARTDRONE_AI_PROVIDER=OLLAMA
   ```

4. Chạy backend như bình thường. Log khởi động phải có dòng `AI provider: Ollama, model=qwen2.5:3b`.

Kiểm tra Ollama đang chạy: mở http://localhost:11434 (hiện `Ollama is running`), hoặc chạy `ollama list` để xem model đã tải.

### Dùng chung một máy chạy Ollama cho cả nhóm

Máy không có GPU vẫn dùng được AI bằng cách gọi sang máy có Ollama trong cùng mạng Wi-Fi:

- Trên máy chạy Ollama: đặt biến môi trường hệ thống `OLLAMA_HOST=0.0.0.0`, khởi động lại Ollama và cho phép cổng
  `11434` qua tường lửa (chỉ trong mạng nội bộ, không mở ra Internet).
- Trên máy khác, trong `.env`: `SMARTDRONE_AI_OLLAMA_BASE_URL=http://<IP-máy-chạy-Ollama>:11434`.

### Lỗi thường gặp

| Hiện tượng | Nguyên nhân | Cách xử lý |
|---|---|---|
| `503 AI_PROVIDER_UNAVAILABLE`, log `Không kết nối được Ollama` | Ollama chưa chạy hoặc sai địa chỉ | Mở ứng dụng Ollama; kiểm tra `SMARTDRONE_AI_OLLAMA_BASE_URL` |
| `503 AI_NOT_CONFIGURED`, log `Ollama chưa có model` | Chưa tải model | `ollama pull <model>` |
| `504 AI_TIMEOUT` ở câu hỏi đầu tiên | Đang nạp model vào bộ nhớ | Hỏi lại; trước khi demo nên hỏi thử một câu để nạp sẵn |
| `429 AI_RATE_LIMITED` khi nhiều người cùng hỏi | Hàng chờ Ollama đầy | Chờ rồi hỏi lại; máy mạnh có thể tăng `smartdrone.ai.ollama.max-concurrent` |
| `502 AI_RESPONSE_INVALID` thỉnh thoảng | Model nhỏ trả JSON sai | Hỏi lại; nếu thường xuyên thì thử model lớn hơn (`qwen2.5:7b`) |
