-- Dữ liệu cho kịch bản demo 15 phút (tài liệu "kich-ban-demo-15-phut.docx", mục 5.1).
-- Tạo sẵn để người chạy demo không phải bấm tay:
--   * 4 đơn ghép chuyến G1-G4: cùng tuyến Trạm Khánh Hội -> Trạm Tân Hưng, ĐÃ LÊN LỊCH, CHƯA NHẬN KIỆN.
--     Khối lượng 3000 / 2000 / 1500 / 500 g (G1+G2 = 5,0 kg đầy chuyến; G3+G4 = 2,0 kg chờ ghép).
--   * 1 đơn dự phòng D ở trạng thái CHỜ NHẬN (dùng khi bước bay bị kẹt).
--   * Gán dispatcher/operator/manager @demo.local vào MỌI trạm đang hoạt động
--     (seeder "demo" chỉ gán 4 trạm trung tâm, thiếu Trạm Tân Hưng nên không xác nhận giao được).
--   * Sạc đầy (100%) các drone đang rảnh (IDLE) ở trạm gửi để chắc chắn có drone cho G1-G4.
--
-- Mã đơn CỐ ĐỊNH (web hiển thị 8 ký tự đầu của id):
--   G1 #DE300001   G2 #DE300002   G3 #DE300003   G4 #DE300004   D #DE3000D0
--
-- CHẠY LẠI BAO NHIÊU LẦN CŨNG ĐƯỢC: mỗi lần chạy xóa sạch 5 đơn trên (kèm lịch sử, chuyến drone, mã OTP,
-- bằng chứng giao, thông báo) rồi tạo lại từ đầu. Sau mỗi lần tập demo chỉ cần chạy lại script này.
--
-- Yêu cầu: backend đã chạy ít nhất một lần với profile sqlserver,demo,wards (có tài khoản *@demo.local và 120 trạm).
-- Chạy (nên chạy trong ngày demo, khoảng 1 tiếng trước giờ demo):
--   sqlcmd -S localhost -U sa -P "Smart@Drone2026" -d smartdrone -I -f 65001 -i demo-kich-ban-15-phut.sql
-- hoặc mở trong SSMS, chọn database smartdrone rồi Execute.
--
-- Muốn đổi tuyến (khi trạm gửi không đủ drone): sửa 2 tên trạm ở @PickupName / @DropoffName bên dưới.
SET NOCOUNT ON;
SET XACT_ABORT ON;

DECLARE @PickupName  nvarchar(200) = N'Trạm Khánh Hội';
DECLARE @DropoffName nvarchar(200) = N'Trạm Tân Hưng';

-- ---------------------------------------------------------------- Kiểm tra điều kiện
DECLARE @now datetimeoffset(6) = TODATETIMEOFFSET(SYSUTCDATETIME(), '+00:00');

DECLARE @cust uniqueidentifier = (SELECT id FROM users WHERE email = 'customer@demo.local');
DECLARE @disp uniqueidentifier = (SELECT id FROM users WHERE email = 'dispatcher@demo.local');
DECLARE @oper uniqueidentifier = (SELECT id FROM users WHERE email = 'operator@demo.local');
DECLARE @mgr  uniqueidentifier = (SELECT id FROM users WHERE email = 'manager@demo.local');
IF @cust IS NULL OR @disp IS NULL OR @oper IS NULL OR @mgr IS NULL
    THROW 50001, N'Thiếu tài khoản *@demo.local. Chạy backend với profile "sqlserver,demo,wards" một lần rồi chạy lại.', 1;

DECLARE @custName nvarchar(120) = (SELECT full_name FROM users WHERE id = @cust);
DECLARE @custPhone varchar(20) = ISNULL((SELECT phone FROM users WHERE id = @cust), '0907654321');

DECLARE @pu uniqueidentifier, @puLat float, @puLng float, @puStatus nvarchar(30);
DECLARE @dr uniqueidentifier, @drLat float, @drLng float, @drStatus nvarchar(30);
SELECT TOP 1 @pu = id, @puLat = latitude, @puLng = longitude, @puStatus = status
FROM stations WHERE name IN (@PickupName, @PickupName + N' 1') ORDER BY name;
SELECT TOP 1 @dr = id, @drLat = latitude, @drLng = longitude, @drStatus = status
FROM stations WHERE name IN (@DropoffName, @DropoffName + N' 1') ORDER BY name;
IF @pu IS NULL OR @dr IS NULL
    THROW 50002, N'Không tìm thấy trạm gửi hoặc trạm nhận. Kiểm tra tên trạm ở đầu script (profile "wards" đã chạy chưa?).', 1;
IF @puStatus <> 'ACTIVE' OR @drStatus <> 'ACTIVE'
    THROW 50003, N'Trạm gửi hoặc trạm nhận đang không Hoạt động (bảo trì/ngừng/vùng cấm). Đổi tuyến ở đầu script.', 1;

-- Bảng giá hiện hành (giống PricingService); thiếu bảng thì dùng giá mặc định của dữ liệu mẫu.
DECLARE @base bigint = 15000, @medium bigint = 10000, @bulky bigint = 20000, @perKm bigint = 1000, @rev bigint = 1;
IF OBJECT_ID('pricing_policy') IS NOT NULL AND EXISTS (SELECT 1 FROM pricing_policy)
    SELECT TOP 1 @base = base_fee, @medium = medium_fee, @bulky = bulky_fee, @perKm = per_km_fee, @rev = revision
    FROM pricing_policy;

-- Khung giờ của G1-G4: khung 30 phút gần nhất, bắt đầu cách hiện tại ít nhất 30 phút (đúng luật lên lịch).
DECLARE @t datetime2(0) = CAST(DATEADD(minute, 30, @now) AS datetime2(0));
DECLARE @slotG datetimeoffset(6) = TODATETIMEOFFSET(
    DATEADD(minute, (DATEDIFF(minute, '2000-01-01', @t) + 29) / 30 * 30, CAST('2000-01-01' AS datetime2(0))), '+00:00');
-- Khung giờ của D: khung đã bắt đầu khoảng 1 tiếng trước (đơn đã bay xong, đang chờ người nhận).
DECLARE @slotD datetimeoffset(6) = DATEADD(minute, -60, @slotG);

-- ---------------------------------------------------------------- Danh sách đơn (id cố định)
DECLARE @o TABLE (
    k int PRIMARY KEY, label nvarchar(10), id uniqueidentifier, attempt_id uniqueidentifier, package_id uniqueidentifier,
    status varchar(20), ver int, grams int, l float, w float, h float, descr nvarchar(200),
    rname nvarchar(120), rphone varchar(20), created datetimeoffset(6), slot datetimeoffset(6));
INSERT @o VALUES
 (1, N'G1', 'DE300001-0000-4000-8000-000000000001', 'DE310001-0000-4000-8000-000000000001', 'DE320001-0000-4000-8000-000000000001',
  'SCHEDULED', 2, 3000, 30, 20, 15, N'Linh kiện điện tử (G1)', N'Trần Thị Mỹ Linh', '0911000001', DATEADD(minute, -50, @now), @slotG),
 (2, N'G2', 'DE300002-0000-4000-8000-000000000002', 'DE310002-0000-4000-8000-000000000002', 'DE320002-0000-4000-8000-000000000002',
  'SCHEDULED', 2, 2000, 30, 20, 15, N'Hộp thuốc (G2)', N'Lê Văn Phúc', '0911000002', DATEADD(minute, -48, @now), @slotG),
 (3, N'G3', 'DE300003-0000-4000-8000-000000000003', 'DE310003-0000-4000-8000-000000000003', 'DE320003-0000-4000-8000-000000000003',
  'SCHEDULED', 2, 1500, 25, 20, 10, N'Mỹ phẩm (G3)', N'Phạm Thu Trang', '0911000003', DATEADD(minute, -46, @now), @slotG),
 (4, N'G4', 'DE300004-0000-4000-8000-000000000004', 'DE310004-0000-4000-8000-000000000004', 'DE320004-0000-4000-8000-000000000004',
  'SCHEDULED', 2,  500, 20, 15, 10, N'Tài liệu (G4)', N'Võ Minh Khôi', '0911000004', DATEADD(minute, -44, @now), @slotG),
 (5, N'D',  'DE3000D0-0000-4000-8000-0000000000D0', 'DE3100D0-0000-4000-8000-0000000000D0', 'DE3200D0-0000-4000-8000-0000000000D0',
  'AWAITING_PICKUP', 5, 1000, 20, 15, 10, N'Phụ kiện điện thoại (D - dự phòng)', N'Đặng Ngọc Hân', '0911000099', DATEADD(minute, -150, @now), @slotD);

-- Các bước trạng thái (giống demo-50-users.sql). G dừng ở bước 2 (SCHEDULE), D dừng ở bước 5 (ARRIVE).
DECLARE @step TABLE (v int, action varchar(30), f varchar(20), t varchar(20), who varchar(30));
INSERT @step VALUES
 (0, NULL,       NULL,        'PENDING',         'CUSTOMER'),
 (1, 'APPROVE',  'PENDING',   'APPROVED',        'DISPATCHER'),
 (2, 'SCHEDULE', 'APPROVED',  'SCHEDULED',       'DISPATCHER'),
 (3, 'RECEIVE',  'SCHEDULED', 'PREPARING',       'STATION_OPERATOR'),
 (4, 'DISPATCH', 'PREPARING', 'IN_TRANSIT',      'STATION_OPERATOR'),
 (5, 'ARRIVE',   'IN_TRANSIT','AWAITING_PICKUP', 'STATION_OPERATOR');

DECLARE @ids TABLE (id uniqueidentifier PRIMARY KEY);
INSERT @ids SELECT id FROM @o;

BEGIN TRANSACTION;

-- ---------------------------------------------------------------- 1. Dọn dữ liệu của lần chạy trước
-- Drone đang giữ chuyến của các đơn này thì trả về rảnh; drone đang bay thì đặt về trạm đích của chuyến.
UPDATE d SET d.status = 'IDLE', d.station_id = ISNULL(d.station_id, a.dropoff_station_id)
FROM drones d
JOIN drone_assignments a ON a.drone_id = d.id
WHERE a.order_id IN (SELECT id FROM @ids) AND a.status IN ('ASSIGNED', 'IN_FLIGHT')
  AND d.status = 'IN_FLIGHT'
  AND NOT EXISTS (SELECT 1 FROM drone_assignments x WHERE x.drone_id = d.id
                  AND x.status IN ('ASSIGNED', 'IN_FLIGHT') AND x.order_id NOT IN (SELECT id FROM @ids));
DELETE FROM drone_assignments      WHERE order_id IN (SELECT id FROM @ids);
DELETE FROM delivery_confirmations WHERE order_id IN (SELECT id FROM @ids);
DELETE FROM pickup_challenges      WHERE order_id IN (SELECT id FROM @ids);
DELETE FROM customer_notifications WHERE order_id IN (SELECT id FROM @ids);
IF OBJECT_ID('ai_chat_conversations') IS NOT NULL
    DELETE FROM ai_chat_conversations WHERE order_id IN (SELECT id FROM @ids);
IF OBJECT_ID('idempotency_keys') IS NOT NULL
    DELETE FROM idempotency_keys WHERE order_id IN (SELECT id FROM @ids);
IF OBJECT_ID('order_package_photos') IS NOT NULL
    DELETE FROM order_package_photos WHERE package_id IN (SELECT id FROM order_packages WHERE order_id IN (SELECT id FROM @ids));
DELETE FROM order_packages         WHERE order_id IN (SELECT id FROM @ids);
DELETE FROM order_status_history   WHERE order_id IN (SELECT id FROM @ids);
DELETE FROM delivery_attempts      WHERE order_id IN (SELECT id FROM @ids);
DELETE FROM orders                 WHERE id IN (SELECT id FROM @ids);

-- ---------------------------------------------------------------- 2. Phân công nhân viên demo vào mọi trạm đang hoạt động
INSERT staff_station_assignments(id, staff_id, station_id, assigned_at)
SELECT NEWID(), u.id, s.id, @now
FROM users u CROSS JOIN stations s
WHERE u.id IN (@disp, @oper, @mgr) AND s.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM staff_station_assignments x WHERE x.staff_id = u.id AND x.station_id = s.id);

-- ---------------------------------------------------------------- 3. Tạo đơn
-- Quãng đường và cước: cùng công thức PricingService (Haversine; 5 km đầu 100%, 10 km tiếp 75%, sau đó 50%, làm tròn lên nghìn).
DECLARE @a float = POWER(SIN(RADIANS(@drLat - @puLat) / 2), 2)
    + COS(RADIANS(@puLat)) * COS(RADIANS(@drLat)) * POWER(SIN(RADIANS(@drLng - @puLng) / 2), 2);
DECLARE @km float = 6371 * 2 * ATN2(SQRT(@a), SQRT(1 - @a));
DECLARE @distFee bigint = CAST(CEILING((
      CASE WHEN @km < 5 THEN @km ELSE 5 END * @perKm
    + CASE WHEN @km <= 5 THEN 0 WHEN @km >= 15 THEN 10 ELSE @km - 5 END * @perKm * 0.75
    + CASE WHEN @km > 15 THEN @km - 15 ELSE 0 END * @perKm * 0.5) / 1000.0) AS bigint) * 1000;

INSERT orders(id, version, customer_id, status, pickup_station_id, dropoff_station_id,
    pickup_contact_name, pickup_contact_phone, pickup_address_line, pickup_latitude, pickup_longitude,
    recipient_name, recipient_phone, recipient_address_line, recipient_latitude, recipient_longitude,
    pickup_method, proposed_price_accepted,
    price_tier, price_distance_km, price_base_fee, price_category_fee, price_distance_fee, price_total_fee,
    price_per_km_fee, price_policy_revision, price_approximate, created_at, updated_at)
SELECT o.id, o.ver, @cust, o.status, @pu, @dr,
    @custName, @custPhone, N'Gần ' + @PickupName + N' (' + o.label + N')', @puLat + 0.0012, @puLng + 0.0010,
    o.rname, o.rphone, N'Gần ' + @DropoffName + N' (' + o.label + N')', @drLat - 0.0012, @drLng - 0.0010,
    'DROP_OFF', 0,
    tier.v, ROUND(@km, 2), @base,
    CASE tier.v WHEN 'SMALL' THEN 0 WHEN 'MEDIUM' THEN @medium ELSE @bulky END, @distFee,
    @base + CASE tier.v WHEN 'SMALL' THEN 0 WHEN 'MEDIUM' THEN @medium ELSE @bulky END + @distFee,
    @perKm, @rev, 0, o.created, DATEADD(minute, 5 * o.ver, o.created)
FROM @o o
-- Phân loại giống PricingService.tier: lấy max(cân thật, thể tích/5000).
CROSS APPLY (SELECT CASE
    WHEN (SELECT MAX(x) FROM (VALUES (o.grams / 1000.0), (o.l * o.w * o.h / 5000.0)) v(x)) <= 1
         AND (SELECT MAX(x) FROM (VALUES (o.l), (o.w), (o.h)) v(x)) <= 30 THEN 'SMALL'
    WHEN (SELECT MAX(x) FROM (VALUES (o.grams / 1000.0), (o.l * o.w * o.h / 5000.0)) v(x)) <= 3
         AND (SELECT MAX(x) FROM (VALUES (o.l), (o.w), (o.h)) v(x)) <= 50 THEN 'MEDIUM'
    ELSE 'BULKY' END AS v) tier;

INSERT order_packages(id, order_id, description, weight_grams, length_cm, width_cm, height_cm, created_at, updated_at)
SELECT o.package_id, o.id, o.descr, o.grams, o.l, o.w, o.h, o.created, o.created FROM @o o;

INSERT delivery_attempts(id, order_id, attempt_no, pickup_station_id, dropoff_station_id,
    slot_start, slot_end, status, created_by, created_at, released_at)
SELECT o.attempt_id, o.id, 1, @pu, @dr, o.slot, DATEADD(minute, 30, o.slot), 'ACTIVE', @disp,
    DATEADD(minute, 10, o.created), NULL
FROM @o o;

INSERT order_status_history(id, order_id, order_version, from_status, to_status, action, actor_id, actor_role,
    source, reason, reason_code, attempt_id, trace_id, occurred_at)
SELECT NEWID(), o.id, s.v, s.f, s.t, s.action,
    CASE s.who WHEN 'CUSTOMER' THEN @cust WHEN 'DISPATCHER' THEN @disp ELSE @oper END, s.who,
    'API', NULL, NULL, CASE WHEN s.v >= 2 THEN o.attempt_id END, CAST(NEWID() AS varchar(36)),
    DATEADD(minute, 5 * s.v, o.created)
FROM @o o JOIN @step s ON s.v <= o.ver;

-- ---------------------------------------------------------------- 4. Drone ở trạm gửi
-- Drone đang rảnh (không cắm sạc) ở trạm gửi được sạc đầy để G1-G4 có drone ngay, không phải chờ sạc.
UPDATE drones SET battery_percent = 100 WHERE station_id = @pu AND status = 'IDLE';

COMMIT TRANSACTION;

-- ---------------------------------------------------------------- Kết quả
SELECT o.label AS don, N'#' + LEFT(CAST(o.id AS varchar(36)), 8) AS ma_don,
       CASE o.status WHEN 'SCHEDULED' THEN N'Đã lên lịch (chưa nhận kiện)' ELSE N'Chờ nhận' END AS trang_thai,
       o.grams AS gram, ord.price_tier AS phan_loai, ord.price_total_fee AS cuoc_vnd,
       @PickupName + N' -> ' + @DropoffName AS tuyen,
       FORMAT(SWITCHOFFSET(o.slot, '+07:00'), 'HH:mm dd/MM') AS khung_gio_vn
FROM @o o JOIN orders ord ON ord.id = o.id ORDER BY o.k;

DECLARE @idle int = (SELECT COUNT(*) FROM drones WHERE station_id = @pu AND status = 'IDLE');
DECLARE @all int = (SELECT COUNT(*) FROM drones WHERE station_id = @pu);
SELECT @PickupName AS tram_gui, @all AS so_drone, @idle AS drone_ranh_pin_100,
       CASE WHEN @idle >= 2 THEN N'OK: đủ drone cho 2 chuyến'
            ELSE N'CẢNH BÁO: dưới 2 drone rảnh ở trạm gửi, mở Điều phối drone kiểm tra hoặc đổi tuyến' END AS ghi_chu;
