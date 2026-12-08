-- SQL Server: thêm cách kiện tới trạm gửi cho đơn hàng. Chạy một lần; chạy lại vẫn an toàn.
--   DROP_OFF    = khách tự mang kiện tới trạm gửi (mặc định, gồm mọi đơn cũ)
--   HOME_PICKUP = nhân viên trạm tới địa chỉ lấy hàng để nhận kiện
-- Cột cho phép NULL để thêm được vào bảng đã có dữ liệu; backend coi NULL là DROP_OFF.
IF COL_LENGTH('dbo.orders', 'pickup_method') IS NULL
    ALTER TABLE dbo.orders ADD pickup_method varchar(20) NULL;
