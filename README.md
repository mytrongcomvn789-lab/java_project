# SmartDroneDelivery

Nền tảng quản lý giao hàng bằng drone.

Stack: Spring Boot (Java 21) | SQL Server | React (Vite) | Flutter | Docker

## Chạy nhanh

```powershell
Copy-Item .env.example .env
docker compose up -d
Set-Location backend; mvn spring-boot:run
Set-Location ..\web; npm install; npm run dev
Set-Location ..\mobile; flutter pub get; flutter run
```

`docker compose up -d` starts SQL Server, creates the `smartdrone` database, and starts MinIO.
Replace the sample values in `.env` before using them.

Backend tự đọc file `.env` ở thư mục gốc khi khởi động, nên không cần đặt biến môi trường bằng tay.
Khóa MinIO lấy từ `MINIO_ROOT_USER`/`MINIO_ROOT_PASSWORD` nếu chưa đặt `MINIO_ACCESS_KEY`/`MINIO_SECRET_KEY`.
Tải ảnh (gói hàng, xác nhận giao) cần MinIO đang chạy: mở Docker Desktop trước khi chạy backend.
Máy đã cài sẵn SQL Server thì chỉ bật MinIO để tránh trùng cổng 1433: `docker compose up -d minio`.

Chạy backend không cần SQL Server (dữ liệu thử trong RAM):
`mvn spring-boot:run "-Dspring-boot.run.profiles=h2"` tại thư mục `backend`.

Hướng dẫn mục 3.1: [Hồ sơ và địa chỉ](docs/05-api/addresses-api.md).
Hướng dẫn mục 3.2: [API trạm hạ cánh](docs/05-api/stations-api.md).
Hướng dẫn mục 4.1: [Duyệt/từ chối đơn](docs/05-api/order-review-api.md).
Kết quả kiểm thử 4.1: [Báo cáo APDDMP-30](docs/07-testing/APDDMP-30-report.md).
Hướng dẫn mục 5.3: [API xuất Excel/PDF](docs/05-api/5.3-report-export-api.md).
Kết quả kiểm thử 5.3: [Báo cáo xuất báo cáo](docs/07-testing/5.3-report-export.md).

Frontend: `http://localhost:5173`; Swagger: `http://localhost:5000/api/swagger-ui/index.html`.
