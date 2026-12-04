-- Chạy một lần trên SQL Server hiện có trước khi triển khai backend mới.
-- Giữ các trạm của đơn cũ; chỉ đơn mới PENDING mới để trống trạm chính thức.
IF COL_LENGTH('dbo.orders', 'suggested_pickup_station_id') IS NULL
    ALTER TABLE dbo.orders ADD suggested_pickup_station_id uniqueidentifier NULL;
IF COL_LENGTH('dbo.orders', 'suggested_dropoff_station_id') IS NULL
    ALTER TABLE dbo.orders ADD suggested_dropoff_station_id uniqueidentifier NULL;
IF COL_LENGTH('dbo.orders', 'pickup_contact_name') IS NULL
    ALTER TABLE dbo.orders ADD pickup_contact_name nvarchar(120) NULL;
IF COL_LENGTH('dbo.orders', 'pickup_contact_phone') IS NULL
    ALTER TABLE dbo.orders ADD pickup_contact_phone varchar(20) NULL;
IF COL_LENGTH('dbo.orders', 'pickup_address_line') IS NULL
    ALTER TABLE dbo.orders ADD pickup_address_line nvarchar(500) NULL;
IF COL_LENGTH('dbo.orders', 'pickup_latitude') IS NULL
    ALTER TABLE dbo.orders ADD pickup_latitude float NULL;
IF COL_LENGTH('dbo.orders', 'pickup_longitude') IS NULL
    ALTER TABLE dbo.orders ADD pickup_longitude float NULL;
GO

-- GO ở trên bắt buộc: SQL Server biên dịch cả batch trước khi chạy nên UPDATE không thấy cột vừa thêm.
UPDATE dbo.orders
SET suggested_pickup_station_id = COALESCE(suggested_pickup_station_id, pickup_station_id),
    suggested_dropoff_station_id = COALESCE(suggested_dropoff_station_id, dropoff_station_id)
WHERE suggested_pickup_station_id IS NULL OR suggested_dropoff_station_id IS NULL;

GO

-- Cho phép trạm chính thức để trống. Hai chỉ mục 3.7 phụ thuộc hai cột này nên SQL Server chặn
-- ALTER COLUMN: xóa chỉ mục, đổi cột rồi tạo lại, tất cả trong một transaction.
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'dbo.orders')
           AND name IN (N'pickup_station_id', N'dropoff_station_id') AND is_nullable = 0)
BEGIN
    SET XACT_ABORT ON;
    BEGIN TRANSACTION;
    IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_orders_pickup_created' AND object_id = OBJECT_ID(N'dbo.orders'))
        DROP INDEX ix_orders_pickup_created ON dbo.orders;
    IF EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'ix_orders_dropoff_created' AND object_id = OBJECT_ID(N'dbo.orders'))
        DROP INDEX ix_orders_dropoff_created ON dbo.orders;
    ALTER TABLE dbo.orders ALTER COLUMN pickup_station_id uniqueidentifier NULL;
    ALTER TABLE dbo.orders ALTER COLUMN dropoff_station_id uniqueidentifier NULL;
    CREATE INDEX ix_orders_pickup_created ON dbo.orders (pickup_station_id, created_at);
    CREATE INDEX ix_orders_dropoff_created ON dbo.orders (dropoff_station_id, created_at);
    COMMIT TRANSACTION;
END;
