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

UPDATE dbo.orders
SET suggested_pickup_station_id = COALESCE(suggested_pickup_station_id, pickup_station_id),
    suggested_dropoff_station_id = COALESCE(suggested_dropoff_station_id, dropoff_station_id)
WHERE suggested_pickup_station_id IS NULL OR suggested_dropoff_station_id IS NULL;

ALTER TABLE dbo.orders ALTER COLUMN pickup_station_id uniqueidentifier NULL;
ALTER TABLE dbo.orders ALTER COLUMN dropoff_station_id uniqueidentifier NULL;
