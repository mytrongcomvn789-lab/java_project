-- Dữ liệu demo: 50 khách hàng khach01..khach50@demo.local, mỗi người 5-10 đơn rải trong 60 ngày.
-- Mật khẩu giống tài khoản customer@demo.local (cần chạy backend với profile "demo" ít nhất một lần).
-- Chạy: sqlcmd ... -I -f 65001 -i demo-50-users.sql   (chạy lại thì báo đã có, không tạo trùng)
-- Dọn dữ liệu này:
--   DECLARE @u TABLE (id uniqueidentifier); INSERT @u SELECT id FROM users WHERE email LIKE 'khach[0-9][0-9]@demo.local';
--   DELETE FROM delivery_attempts    WHERE order_id IN (SELECT id FROM orders WHERE customer_id IN (SELECT id FROM @u));
--   DELETE FROM order_status_history WHERE order_id IN (SELECT id FROM orders WHERE customer_id IN (SELECT id FROM @u));
--   DELETE FROM order_packages       WHERE order_id IN (SELECT id FROM orders WHERE customer_id IN (SELECT id FROM @u));
--   DELETE FROM orders WHERE customer_id IN (SELECT id FROM @u);
--   DELETE FROM users  WHERE id IN (SELECT id FROM @u);
-- (Nếu đã thao tác trên các đơn này thì có thể còn thông báo, nhật ký trỏ tới chúng.)
SET NOCOUNT ON;
SET XACT_ABORT ON;

IF EXISTS (SELECT 1 FROM users WHERE email LIKE 'khach[0-9][0-9]@demo.local')
    THROW 50001, N'Dữ liệu 50 khách demo đã có.', 1;

DECLARE @now datetimeoffset = SYSDATETIMEOFFSET();
DECLARE @hash varchar(255) = (SELECT password_hash FROM users WHERE email = 'customer@demo.local');
DECLARE @role bigint = (SELECT id FROM roles WHERE name = 'CUSTOMER');
DECLARE @disp uniqueidentifier = (SELECT TOP 1 u.id FROM users u JOIN roles r ON r.id = u.role_id
    WHERE r.name = 'DISPATCHER' ORDER BY CASE u.email WHEN 'dispatcher@demo.local' THEN 0 ELSE 1 END);
DECLARE @oper uniqueidentifier = (SELECT TOP 1 u.id FROM users u JOIN roles r ON r.id = u.role_id
    WHERE r.name = 'STATION_OPERATOR' ORDER BY CASE u.email WHEN 'operator@demo.local' THEN 0 ELSE 1 END);
IF @hash IS NULL OR @disp IS NULL OR @oper IS NULL
    THROW 50002, N'Thiếu tài khoản demo. Chạy backend với profile "demo" một lần rồi chạy lại script.', 1;

-- Trạm: 8 trạm đang hoạt động gần trung tâm (chợ Bến Thành) nhất, để quãng bay hợp lý.
DECLARE @st TABLE (n int PRIMARY KEY, id uniqueidentifier, name nvarchar(200), lat float, lng float);
INSERT @st
SELECT TOP 8 ROW_NUMBER() OVER (ORDER BY d.d2, s.name), s.id, s.name, s.latitude, s.longitude
FROM stations s
CROSS APPLY (SELECT SQUARE(s.latitude - 10.7725) + SQUARE(s.longitude - 106.698) AS d2) d
WHERE s.status = 'ACTIVE' AND s.name NOT LIKE 'tram %'
ORDER BY d.d2, s.name;
DECLARE @ns int = (SELECT COUNT(*) FROM @st);
IF @ns < 2 THROW 50003, N'Cần ít nhất 2 trạm đang hoạt động.', 1;

DECLARE @base bigint = 15000, @medium bigint = 10000, @perKm bigint = 4000, @rev bigint = 1;
IF OBJECT_ID('pricing_policy') IS NOT NULL
    SELECT @base = base_fee, @medium = medium_fee, @perKm = per_km_fee, @rev = revision FROM pricing_policy;

-- 50 khách
DECLARE @ho TABLE (i int IDENTITY(0,1), v nvarchar(20));
INSERT @ho(v) VALUES (N'Nguyễn'),(N'Trần'),(N'Lê'),(N'Phạm'),(N'Hoàng'),(N'Võ'),(N'Đặng'),(N'Bùi'),(N'Đỗ'),(N'Ngô');
DECLARE @ten TABLE (i int IDENTITY(0,1), v nvarchar(30));
INSERT @ten(v) VALUES (N'Minh Anh'),(N'Quốc Bảo'),(N'Thị Cúc'),(N'Văn Dũng'),(N'Thu Hà'),(N'Gia Huy'),(N'Ngọc Lan'),
    (N'Hoàng Long'),(N'Thị Mai'),(N'Thanh Nam'),(N'Bích Ngọc'),(N'Đức Phát'),(N'Như Quỳnh');

DECLARE @cust TABLE (n int PRIMARY KEY, id uniqueidentifier, name nvarchar(60), phone varchar(20), cnt int);
WITH num AS (SELECT TOP 50 ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS n FROM sys.all_objects)
INSERT @cust
SELECT num.n, NEWID(), h.v + N' ' + t.v, '093' + RIGHT('0000000' + CAST(num.n * 13579 AS varchar(10)), 7),
       5 + ABS(CHECKSUM(NEWID())) % 6
FROM num JOIN @ho h ON h.i = num.n % 10 JOIN @ten t ON t.i = num.n % 13;

-- Đơn: trạng thái chia theo tỷ lệ cố định (k % 50), còn lại ngẫu nhiên.
DECLARE @o TABLE (k int PRIMARY KEY, id uniqueidentifier, c int, status varchar(20), pu int, dr int,
    created datetimeoffset, step_min int, grams int, medium bit);
WITH expanded AS (
    SELECT c.n AS c, ROW_NUMBER() OVER (ORDER BY NEWID()) AS k
    FROM @cust c CROSS APPLY (SELECT TOP (c.cnt) 1 AS x FROM sys.all_objects) e
)
INSERT @o(k, id, c, status, pu, dr, created, step_min, grams, medium)
SELECT k, NEWID(), c,
    CASE WHEN k % 50 < 31 THEN 'DELIVERED'
         WHEN k % 50 < 34 THEN 'CANCELLED'
         WHEN k % 50 < 36 THEN 'REJECTED'
         WHEN k % 50 < 38 THEN 'RETURNED'
         WHEN k % 50 < 43 THEN 'PENDING'
         WHEN k % 50 < 46 THEN 'APPROVED'
         WHEN k % 50 < 48 THEN 'SCHEDULED'
         WHEN k % 50 < 49 THEN 'AWAITING_PICKUP'
         ELSE 'FAILED' END,
    1 + ABS(CHECKSUM(NEWID())) % @ns, 0, @now, 8 + ABS(CHECKSUM(NEWID())) % 10,
    200 + ABS(CHECKSUM(NEWID())) % 2600, 0
FROM expanded;

UPDATE @o SET
    dr = 1 + (pu - 1 + 1 + ABS(CHECKSUM(NEWID())) % (@ns - 1)) % @ns,   -- luôn khác trạm gửi
    medium = CASE WHEN grams > 1000 THEN 1 ELSE 0 END,
    created = DATEADD(minute, -CASE
        WHEN status IN ('DELIVERED','CANCELLED','REJECTED','RETURNED') THEN 2880 + ABS(CHECKSUM(NEWID())) % 83520  -- 2-60 ngày
        WHEN status = 'AWAITING_PICKUP' THEN 120 + ABS(CHECKSUM(NEWID())) % 120
        ELSE 120 + ABS(CHECKSUM(NEWID())) % 1800 END, @now);                                                       -- 2-32 giờ

-- Các bước chuyển trạng thái của từng trạng thái cuối.
DECLARE @step TABLE (v int, action varchar(30), f varchar(20), t varchar(20), who varchar(30));
INSERT @step VALUES
 (1,'APPROVE','PENDING','APPROVED','DISPATCHER'), (2,'SCHEDULE','APPROVED','SCHEDULED','DISPATCHER'),
 (3,'RECEIVE','SCHEDULED','PREPARING','STATION_OPERATOR'), (4,'DISPATCH','PREPARING','IN_TRANSIT','STATION_OPERATOR'),
 (5,'ARRIVE','IN_TRANSIT','AWAITING_PICKUP','STATION_OPERATOR'), (6,'CONFIRM','AWAITING_PICKUP','DELIVERED','STATION_OPERATOR');

DECLARE @h TABLE (k int, v int, action varchar(30), f varchar(20), t varchar(20), who varchar(30));
INSERT @h SELECT k, 0, NULL, NULL, 'PENDING', 'CUSTOMER' FROM @o;
INSERT @h SELECT o.k, s.v, s.action, s.f, s.t, s.who FROM @o o JOIN @step s ON s.v <= CASE o.status
    WHEN 'APPROVED' THEN 1 WHEN 'SCHEDULED' THEN 2 WHEN 'AWAITING_PICKUP' THEN 5 WHEN 'DELIVERED' THEN 6
    WHEN 'FAILED' THEN 4 WHEN 'RETURNED' THEN 4 ELSE 0 END;
INSERT @h SELECT k, 1, 'REJECT', 'PENDING', 'REJECTED', 'DISPATCHER' FROM @o WHERE status = 'REJECTED';
INSERT @h SELECT k, 1, 'CANCEL', 'PENDING', 'CANCELLED', 'CUSTOMER' FROM @o WHERE status = 'CANCELLED';
INSERT @h SELECT k, 5, 'FAIL', 'IN_TRANSIT', 'FAILED', 'STATION_OPERATOR' FROM @o WHERE status IN ('FAILED','RETURNED');
INSERT @h SELECT k, 6, 'START_RETURN', 'FAILED', 'RETURNING', 'DISPATCHER' FROM @o WHERE status = 'RETURNED';
INSERT @h SELECT k, 7, 'COMPLETE_RETURN', 'RETURNING', 'RETURNED', 'STATION_OPERATOR' FROM @o WHERE status = 'RETURNED';

DECLARE @att TABLE (k int PRIMARY KEY, id uniqueidentifier DEFAULT NEWID());
INSERT @att(k) SELECT k FROM @h WHERE action = 'SCHEDULE';

BEGIN TRANSACTION;

INSERT users(id, access_version, created_at, email, enabled, full_name, password_hash, phone, role_id)
SELECT id, 0, DATEADD(day, -61, @now), 'khach' + RIGHT('0' + CAST(n AS varchar(2)), 2) + '@demo.local', 1, name, @hash, phone, @role
FROM @cust;

INSERT orders(id, created_at, customer_id, pickup_station_id, dropoff_station_id,
    pickup_contact_name, pickup_contact_phone, pickup_address_line, pickup_latitude, pickup_longitude,
    recipient_name, recipient_phone, recipient_address_line, recipient_latitude, recipient_longitude,
    status, updated_at, version, proposed_price_accepted,
    price_tier, price_distance_km, price_base_fee, price_category_fee, price_distance_fee, price_total_fee,
    price_per_km_fee, price_policy_revision, price_approximate)
SELECT o.id, o.created, c.id, p.id, d.id,
    c.name, c.phone, N'Gần ' + p.name, p.lat + 0.001, p.lng + 0.001,
    r.name, r.phone, N'Gần ' + d.name, d.lat - 0.001, d.lng - 0.001,
    o.status, DATEADD(minute, o.step_min * v.ver, o.created), v.ver, 0,
    CASE o.medium WHEN 1 THEN 'MEDIUM' ELSE 'SMALL' END, ROUND(km.km, 2), @base, cf.fee, df.fee, @base + cf.fee + df.fee,
    @perKm, @rev, 0
FROM @o o
JOIN @cust c ON c.n = o.c
JOIN @cust r ON r.n = 1 + (o.c + o.k % 49) % 50          -- người nhận là một khách khác
JOIN @st p ON p.n = o.pu
JOIN @st d ON d.n = o.dr
CROSS APPLY (SELECT MAX(h.v) AS ver FROM @h h WHERE h.k = o.k) v
CROSS APPLY (SELECT POWER(SIN(RADIANS(d.lat - p.lat) / 2), 2)
    + COS(RADIANS(p.lat)) * COS(RADIANS(d.lat)) * POWER(SIN(RADIANS(d.lng - p.lng) / 2), 2) AS a) hv
CROSS APPLY (SELECT 6371 * 2 * ATN2(SQRT(hv.a), SQRT(1 - hv.a)) AS km) km
CROSS APPLY (SELECT CASE o.medium WHEN 1 THEN @medium ELSE 0 END AS fee) cf
-- Cùng công thức PricingService.distanceFee: 5 km đầu 100%, 10 km tiếp 75%, sau đó 50%, làm tròn lên nghìn.
CROSS APPLY (SELECT CAST(CEILING((
      CASE WHEN km.km < 5 THEN km.km ELSE 5 END * @perKm
    + CASE WHEN km.km <= 5 THEN 0 WHEN km.km >= 15 THEN 10 ELSE km.km - 5 END * @perKm * 0.75
    + CASE WHEN km.km > 15 THEN km.km - 15 ELSE 0 END * @perKm * 0.5) / 1000.0) AS bigint) * 1000 AS fee) df;

INSERT order_packages(id, created_at, description, height_cm, length_cm, order_id, updated_at, weight_grams, width_cm)
SELECT NEWID(), o.created,
    CHOOSE(1 + o.k % 6, N'Tài liệu', N'Hộp thuốc', N'Linh kiện điện tử', N'Mỹ phẩm', N'Quà tặng', N'Phụ kiện điện thoại'),
    10, 20, o.id, o.created, o.grams, 15
FROM @o o;

INSERT delivery_attempts(id, attempt_no, created_at, created_by, dropoff_station_id, order_id, pickup_station_id,
    released_at, slot_end, slot_start, status)
SELECT a.id, 1, DATEADD(minute, o.step_min * 2, o.created), @disp, d.id, o.id, p.id,
    CASE WHEN o.status = 'RETURNED' THEN DATEADD(minute, o.step_min * 6, o.created) END,
    DATEADD(minute, 30, s.slot), s.slot,
    CASE WHEN o.status = 'RETURNED' THEN 'RELEASED' ELSE 'ACTIVE' END
FROM @att a
JOIN @o o ON o.k = a.k
JOIN @st p ON p.n = o.pu
JOIN @st d ON d.n = o.dr
CROSS APPLY (SELECT CASE WHEN o.status = 'SCHEDULED'
    THEN DATEADD(hour, 2 + o.k % 40, @now)          -- lịch trong tương lai
    ELSE DATEADD(minute, o.step_min * 3, o.created) END AS slot) s;

INSERT order_status_history(id, action, actor_id, actor_role, attempt_id, from_status, occurred_at, order_id,
    order_version, reason, reason_code, source, to_status, trace_id)
SELECT NEWID(), h.action,
    CASE h.who WHEN 'CUSTOMER' THEN c.id WHEN 'DISPATCHER' THEN @disp ELSE @oper END, h.who,
    CASE WHEN h.v >= 2 THEN a.id END, h.f, DATEADD(minute, o.step_min * h.v, o.created), o.id, h.v,
    CASE h.action WHEN 'REJECT' THEN N'Địa chỉ nhận chưa rõ ràng' WHEN 'CANCEL' THEN N'Khách đổi ý'
                  WHEN 'FAIL' THEN N'Drone gặp sự cố kỹ thuật' END,
    CASE h.action WHEN 'FAIL' THEN 'DRONE_FAULT' END,
    'API', h.t, CAST(NEWID() AS varchar(36))
FROM @h h
JOIN @o o ON o.k = h.k
JOIN @cust c ON c.n = o.c
LEFT JOIN @att a ON a.k = h.k;

COMMIT;

SELECT COUNT(*) AS khach, MIN(cnt) AS it_nhat, MAX(cnt) AS nhieu_nhat, SUM(cnt) AS tong_don FROM @cust;
SELECT status, COUNT(*) AS so_don FROM @o GROUP BY status ORDER BY so_don DESC;
