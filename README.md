# SmartDroneDelivery

Nền tảng quản lý giao hàng bằng drone.

Stack: Spring Boot (Java 21) | SQL Server | React (Vite) | Flutter | Docker

## Chạy cả hệ thống bằng Docker (cách nhanh nhất)

```powershell
.\setup.ps1                    # lần đầu: tạo .env từ .env.example, tự đổi cổng nào đang bị chiếm
docker compose up -d --build   # SQL Server, MinIO, backend, web
```

Mở Docker Desktop, bấm vào cổng của container `smartdrone-web` (mặc định `5173`) để mở web.
Swagger: `http://localhost:<WEB_PORT>/swagger`. Trang quản lý MinIO: cổng `9001`.
Tài khoản demo: `customer@demo.local`, `dispatcher@demo.local`, `operator@demo.local`, `manager@demo.local`,
`admin@demo.local`, mật khẩu `Demo@12345`.

- Cổng của từng máy nằm trong `.env` (không commit): `DB_PORT`, `MINIO_PORT`, `MINIO_CONSOLE_PORT`, `BACKEND_PORT`, `WEB_PORT`.
  Trùng cổng thì chạy lại `.\setup.ps1` hoặc sửa `.env`, không sửa `docker-compose.yml`.
- Sửa code xong chạy lại `docker compose up -d --build` để cập nhật.
- PowerShell chặn script: `powershell -ExecutionPolicy Bypass -File .\setup.ps1`.

## Chạy từng phần khi đang code

```powershell
.\setup.ps1
docker compose up -d sqlserver minio       # chỉ database và kho tệp
Set-Location backend; mvn spring-boot:run
Set-Location ..\web; npm install; npm run dev
Set-Location ..\mobile; flutter pub get; flutter run
```

`docker compose up -d sqlserver minio` starts SQL Server, creates the `smartdrone` database, and starts MinIO.
Đừng chạy cùng lúc backend trong Docker và `mvn spring-boot:run` (cùng cổng 5000): tắt bản Docker bằng `docker compose stop backend web`.
Replace the sample values in `.env` before using them.

Backend tự đọc file `.env` ở thư mục gốc khi khởi động, nên không cần đặt biến môi trường bằng tay.
Khóa MinIO lấy từ `MINIO_ROOT_USER`/`MINIO_ROOT_PASSWORD` nếu chưa đặt `MINIO_ACCESS_KEY`/`MINIO_SECRET_KEY`.
Tải ảnh (gói hàng, xác nhận giao) cần MinIO đang chạy: mở Docker Desktop trước khi chạy backend.
Máy đã cài sẵn SQL Server (chiếm cổng 1433) thì `.\setup.ps1` đặt `DB_PORT=1434` cho SQL Server trong Docker.
Backend chạy bằng `mvn` mặc định nối `localhost:1433`; muốn nối SQL Server trong Docker thì thêm vào `.env`:
`DB_URL=jdbc:sqlserver://localhost:1434;databaseName=smartdrone;encrypt=true;trustServerCertificate=true`.

Chạy backend không cần SQL Server (dữ liệu thử trong RAM):
`mvn spring-boot:run "-Dspring-boot.run.profiles=h2"` tại thư mục `backend`.

Gói trạm theo phường (thêm profile `wards`, ví dụ `mvn spring-boot:run "-Dspring-boot.run.profiles=h2,demo,wards"`):
63 phường/xã/đặc khu cấm bay (`seed/hcm-no-fly-wards.txt`) không có trạm; 105 phường/xã còn lại mỗi nơi một trạm chính,
cộng 15 trạm rìa vùng cấm bay (`seed/hcm-edge-stations.csv`) = 120 trạm, kèm thiết bị sạc và drone.
Tên trạm: "Trạm" + tên phường/xã, đánh số khi phường/xã có từ 2 trạm (vd Trạm Bến Thành 1, Trạm Bến Thành 2).
DB đã có dữ liệu cũ: chạy `backend/scripts/6.1-clear-orders-and-no-fly-stations.sql` (xóa mọi đơn và trạm trong vùng cấm, sao lưu trước).
SQL Server dùng chung: chạy `backend/scripts/3.2-hcm-ward-stations.sql`.

Hướng dẫn mục 3.1: [Hồ sơ và địa chỉ](docs/05-api/addresses-api.md).
Hướng dẫn mục 3.2: [API trạm hạ cánh](docs/05-api/stations-api.md).
Hướng dẫn mục 4.1: [Duyệt/từ chối đơn](docs/05-api/order-review-api.md).
Kết quả kiểm thử 4.1: [Báo cáo APDDMP-30](docs/07-testing/APDDMP-30-report.md).
Trợ lý điều phối: [Cách tính và API](docs/05-api/dispatch-advice-api.md), [kịch bản demo](docs/09-final/kich-ban-demo-dieu-phoi.md).
Hướng dẫn mục 5.3: [API xuất Excel/PDF](docs/05-api/5.3-report-export-api.md).
Kết quả kiểm thử 5.3: [Báo cáo xuất báo cáo](docs/07-testing/5.3-report-export.md).

Frontend: `http://localhost:5173`; Swagger: `http://localhost:5000/api/swagger-ui/index.html`.
