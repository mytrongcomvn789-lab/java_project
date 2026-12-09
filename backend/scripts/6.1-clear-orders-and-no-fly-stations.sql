-- Xóa TOÀN BỘ đơn hàng và 63 trạm nằm trong vùng cấm bay (kèm drone, thiết bị sạc, phân công nhân viên).
-- Dùng một lần khi chuyển sang bố cục trạm mới (vùng cấm bay + trạm rìa). KHÔNG hoàn tác được: sao lưu trước, ví dụ
--   BACKUP DATABASE smartdrone TO DISK = N'/var/opt/mssql/data/smartdrone-truoc-khi-xoa.bak' WITH INIT;
-- Sau khi chạy, khởi động lại backend (profile "wards"): seeder tự tạo trạm rìa và đánh số lại tên trạm.
-- Ảnh đơn hàng trên MinIO không bị xóa theo (chỉ xóa bản ghi stored_files); có thể dọn bucket riêng nếu cần.
SET XACT_ABORT ON;
SET NOCOUNT ON;
BEGIN TRANSACTION;

-- 1. Toàn bộ đơn hàng và dữ liệu đi kèm
DELETE FROM order_package_photos;
DELETE FROM order_packages;
DELETE FROM order_status_history;
DELETE FROM delivery_confirmations;
DELETE FROM pickup_challenges;
DELETE FROM drone_assignments;
DELETE FROM delivery_attempts;
DELETE FROM customer_notifications WHERE order_id IS NOT NULL;
DELETE FROM idempotency_keys;
DELETE FROM ai_chat_conversations WHERE order_id IS NOT NULL;
DELETE FROM stored_files; -- mọi tệp hiện có đều là ảnh kiện hàng / ảnh giao hàng của đơn
DELETE FROM orders;
-- Drone đang bận vì chuyến vừa bị xóa thì về rảnh (drone đang sạc giữ nguyên).
UPDATE drones SET status = 'IDLE' WHERE status NOT IN ('IDLE', 'CHARGING');

-- 2. Trạm nằm trong 63 phường/xã/đặc khu cấm bay (seed/hcm-no-fly-wards.txt)
DECLARE @grounded TABLE (id UNIQUEIDENTIFIER PRIMARY KEY);
INSERT INTO @grounded (id)
SELECT id FROM stations WHERE name IN (
    N'Trạm An Hội Đông',
    N'Trạm An Hội Tây',
    N'Trạm An Khánh',
    N'Trạm An Lạc',
    N'Trạm An Nhơn',
    N'Trạm An Phú Đông',
    N'Trạm Bảy Hiền',
    N'Trạm Bình Hòa',
    N'Trạm Bình Hưng Hòa',
    N'Trạm Bình Lợi Trung',
    N'Trạm Bình Tân',
    N'Trạm Bình Thạnh',
    N'Trạm Bình Thới',
    N'Trạm Bình Trị Đông',
    N'Trạm Bình Trưng',
    N'Trạm Bình Quới',
    N'Trạm Cầu Kiệu',
    N'Trạm Diên Hồng',
    N'Trạm Dĩ An',
    N'Trạm Đức Nhuận',
    N'Trạm Đông Hòa',
    N'Trạm Đông Hưng Thuận',
    N'Trạm Gia Định',
    N'Trạm Gò Vấp',
    N'Trạm Hạnh Thông',
    N'Trạm Hiệp Bình',
    N'Trạm Hòa Bình',
    N'Trạm Hòa Hưng',
    N'Trạm Lái Thiêu',
    N'Trạm Linh Xuân',
    N'Trạm Long Bình',
    N'Trạm Nhiêu Lộc',
    N'Trạm Phú Nhuận',
    N'Trạm Phú Thạnh',
    N'Trạm Phú Thọ',
    N'Trạm Phú Thọ Hòa',
    N'Trạm Phước Long',
    N'Trạm Sài Gòn',
    N'Trạm Tam Bình',
    N'Trạm Tăng Nhơn Phú',
    N'Trạm Tân Bình',
    N'Trạm Tân Định',
    N'Trạm Tân Hòa',
    N'Trạm Tân Phú',
    N'Trạm Tân Sơn',
    N'Trạm Tân Sơn Hòa',
    N'Trạm Tân Sơn Nhất',
    N'Trạm Tân Sơn Nhì',
    N'Trạm Tân Tạo',
    N'Trạm Tân Thới Hiệp',
    N'Trạm Tân Vĩnh Lộc',
    N'Trạm Tây Thạnh',
    N'Trạm Thạnh Mỹ Tây',
    N'Trạm Thới An',
    N'Trạm Thông Tây Hội',
    N'Trạm Thủ Đức',
    N'Trạm Trung Mỹ Tây',
    N'Trạm Vĩnh Lộc',
    N'Trạm Xuân Hòa',
    N'Trạm Bà Điểm',
    N'Trạm Bình Lợi',
    N'Trạm Tân Nhựt',
    N'Trạm Côn Đảo'
);
-- Thiết bị sạc ở trạm khác đang giữ drone của các trạm này thì trả chỗ.
UPDATE charging_devices SET drone_id = NULL, charge_started_at = NULL, start_percent = NULL
WHERE drone_id IN (SELECT d.id FROM drones d JOIN @grounded g ON g.id = d.station_id);
DELETE FROM charging_devices WHERE station_id IN (SELECT id FROM @grounded);
DELETE FROM drones WHERE station_id IN (SELECT id FROM @grounded);
DELETE FROM staff_station_assignments WHERE station_id IN (SELECT id FROM @grounded);
DELETE FROM station_status_events WHERE station_id IN (SELECT id FROM @grounded);
DELETE FROM stations WHERE id IN (SELECT id FROM @grounded);

COMMIT TRANSACTION;
SELECT (SELECT COUNT(*) FROM orders) AS orders_left, (SELECT COUNT(*) FROM stations) AS stations_left,
       (SELECT COUNT(*) FROM drones) AS drones_left;
