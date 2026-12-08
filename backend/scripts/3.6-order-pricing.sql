-- Chạy một lần trên SQL Server đã có dữ liệu trước khi triển khai tính cước.
-- Đơn cũ giữ giá NULL: không tự truy thu hoặc áp bảng giá mới hồi tố.
IF COL_LENGTH('dbo.orders', 'price_tier') IS NULL ALTER TABLE dbo.orders ADD price_tier varchar(12) NULL;
IF COL_LENGTH('dbo.orders', 'price_distance_km') IS NULL ALTER TABLE dbo.orders ADD price_distance_km float NULL;
IF COL_LENGTH('dbo.orders', 'price_base_fee') IS NULL ALTER TABLE dbo.orders ADD price_base_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'price_category_fee') IS NULL ALTER TABLE dbo.orders ADD price_category_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'price_distance_fee') IS NULL ALTER TABLE dbo.orders ADD price_distance_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'price_total_fee') IS NULL ALTER TABLE dbo.orders ADD price_total_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'price_per_km_fee') IS NULL ALTER TABLE dbo.orders ADD price_per_km_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'price_policy_revision') IS NULL ALTER TABLE dbo.orders ADD price_policy_revision bigint NULL;
IF COL_LENGTH('dbo.orders', 'price_approximate') IS NULL ALTER TABLE dbo.orders ADD price_approximate bit NULL;
IF COL_LENGTH('dbo.orders', 'proposed_pickup_station_id') IS NULL ALTER TABLE dbo.orders ADD proposed_pickup_station_id uniqueidentifier NULL;
IF COL_LENGTH('dbo.orders', 'proposed_dropoff_station_id') IS NULL ALTER TABLE dbo.orders ADD proposed_dropoff_station_id uniqueidentifier NULL;
IF COL_LENGTH('dbo.orders', 'proposed_distance_km') IS NULL ALTER TABLE dbo.orders ADD proposed_distance_km float NULL;
IF COL_LENGTH('dbo.orders', 'proposed_distance_fee') IS NULL ALTER TABLE dbo.orders ADD proposed_distance_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'proposed_total_fee') IS NULL ALTER TABLE dbo.orders ADD proposed_total_fee bigint NULL;
IF COL_LENGTH('dbo.orders', 'proposed_price_approximate') IS NULL ALTER TABLE dbo.orders ADD proposed_price_approximate bit NULL;
IF COL_LENGTH('dbo.orders', 'proposed_price_accepted') IS NULL ALTER TABLE dbo.orders ADD proposed_price_accepted bit NOT NULL CONSTRAINT df_orders_proposed_price_accepted DEFAULT 0;
GO

-- Backend chạy ddl-auto=update trước script này có thể đã tạo cột cho phép NULL; đơn cũ mang NULL
-- làm lỗi khi đọc đơn (cột map vào boolean). Đưa NULL về 0, thêm mặc định và bắt buộc NOT NULL.
IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'dbo.orders')
           AND name = N'proposed_price_accepted' AND is_nullable = 1)
BEGIN
    UPDATE dbo.orders SET proposed_price_accepted = 0 WHERE proposed_price_accepted IS NULL;
    IF NOT EXISTS (SELECT 1 FROM sys.default_constraints dc
                   JOIN sys.columns c ON c.object_id = dc.parent_object_id AND c.column_id = dc.parent_column_id
                   WHERE dc.parent_object_id = OBJECT_ID(N'dbo.orders') AND c.name = N'proposed_price_accepted')
        ALTER TABLE dbo.orders ADD CONSTRAINT df_orders_proposed_price_accepted DEFAULT 0 FOR proposed_price_accepted;
    ALTER TABLE dbo.orders ALTER COLUMN proposed_price_accepted bit NOT NULL;
END;
GO

IF OBJECT_ID(N'dbo.pricing_policy', N'U') IS NULL
    CREATE TABLE dbo.pricing_policy (
        id int NOT NULL PRIMARY KEY, revision bigint NOT NULL,
        base_fee bigint NOT NULL, medium_fee bigint NOT NULL,
        bulky_fee bigint NOT NULL, per_km_fee bigint NOT NULL
    );
