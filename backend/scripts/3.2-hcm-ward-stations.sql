-- SQL Server: gói trạm theo phường. Mỗi phường/xã/đặc khu của TP.HCM (168 đơn vị, từ 1/7/2025) có một trạm,
-- kèm 4 thiết bị sạc và drone (phường 2, xã/đặc khu 1). Cùng dữ liệu với seed/hcm-ward-stations.csv
-- và WardStationSeeder (profile "wards"); dùng script này cho database SQL Server dùng chung.
-- Tọa độ: OpenStreetMap (© OpenStreetMap contributors, ODbL), lấy ngày 08/12/2026.
--
-- Cần chạy backend ít nhất một lần trước (Hibernate tạo bảng stations, charging_devices, drones).
-- Chạy bằng sqlcmd thì thêm -f 65001 (file UTF-8); thiếu tham số này tên tiếng Việt bị lưu thành dấu '?'.
-- Chạy lại nhiều lần vẫn an toàn: trạm đã có (theo tên) thì bỏ qua; thiết bị và drone chỉ thêm cho trạm chưa có thiết bị.
-- Tên trạm: "Trạm" + tên phường/xã (bỏ chữ Phường/Xã/Đặc khu), ví dụ Trạm Bến Thành, Trạm Củ Chi, Trạm Côn Đảo.
-- Mỗi phường chỉ một trạm: trạm mang tên cũ ("Trạm Phường Bến Thành", "Trạm Demo A-D") được đổi tên và dời
-- sang trạm phường tương ứng, giữ nguyên id nên đơn, drone, phân công cũ không bị mất.
-- Cuối script gán 3 tài khoản nhân viên demo (*@demo.local) vào mọi trạm phường nếu các tài khoản này tồn tại.
SET XACT_ABORT ON;
SET NOCOUNT ON;

DECLARE @W TABLE (code varchar(10) PRIMARY KEY, ward nvarchar(150) NOT NULL, name nvarchar(200) NOT NULL, lat float NOT NULL, lon float NOT NULL,
                  capacity int NOT NULL, drones int NOT NULL, start_pct int NOT NULL, charge_min int NOT NULL, idle_pct int NOT NULL);
INSERT @W (code, ward, name, lat, lon, capacity, drones, start_pct, charge_min, idle_pct) VALUES
    ('HCM001', N'Phường An Hội Tây', N'Trạm An Hội Tây', 10.842149, 106.638677, 6, 2, 20, 5, 80),
    ('HCM002', N'Phường An Hội Đông', N'Trạm An Hội Đông', 10.849848, 106.665035, 6, 2, 57, 18, 87),
    ('HCM003', N'Phường An Khánh', N'Trạm An Khánh', 10.785089, 106.729365, 5, 2, 34, 31, 94),
    ('HCM004', N'Phường An Lạc', N'Trạm An Lạc', 10.738199, 106.614887, 6, 2, 71, 44, 80),
    ('HCM005', N'Phường An Nhơn', N'Trạm An Nhơn', 10.837078, 106.682926, 5, 2, 48, 7, 87),
    ('HCM006', N'Phường An Phú', N'Trạm An Phú', 10.94911, 106.738777, 6, 2, 25, 20, 94),
    ('HCM007', N'Phường An Phú Đông', N'Trạm An Phú Đông', 10.860971, 106.691786, 6, 2, 62, 33, 80),
    ('HCM008', N'Phường An Đông', N'Trạm An Đông', 10.754894, 106.671625, 5, 2, 39, 46, 87),
    ('HCM009', N'Phường Bà Rịa', N'Trạm Bà Rịa', 10.493348, 107.178912, 4, 2, 76, 9, 94),
    ('HCM010', N'Phường Bàn Cờ', N'Trạm Bàn Cờ', 10.770032, 106.682011, 5, 2, 53, 22, 80),
    ('HCM011', N'Phường Bình Cơ', N'Trạm Bình Cơ', 11.114548, 106.753485, 5, 2, 30, 35, 87),
    ('HCM012', N'Phường Bình Dương', N'Trạm Bình Dương', 11.060312, 106.687951, 5, 2, 67, 48, 94),
    ('HCM013', N'Phường Bình Hòa', N'Trạm Bình Hòa', 10.905327, 106.728394, 6, 2, 44, 11, 80),
    ('HCM014', N'Phường Bình Hưng Hòa', N'Trạm Bình Hưng Hòa', 10.797903, 106.603212, 6, 2, 21, 24, 87),
    ('HCM015', N'Phường Bình Lợi Trung', N'Trạm Bình Lợi Trung', 10.8227, 106.703247, 5, 2, 58, 37, 94),
    ('HCM016', N'Phường Bình Phú', N'Trạm Bình Phú', 10.738506, 106.627436, 5, 2, 35, 50, 80),
    ('HCM017', N'Phường Bình Quới', N'Trạm Bình Quới', 10.827337, 106.736878, 4, 2, 72, 13, 87),
    ('HCM018', N'Phường Bình Thạnh', N'Trạm Bình Thạnh', 10.811181, 106.703394, 6, 2, 49, 26, 94),
    ('HCM019', N'Phường Bình Thới', N'Trạm Bình Thới', 10.762969, 106.642326, 5, 2, 26, 39, 80),
    ('HCM020', N'Phường Bình Tiên', N'Trạm Bình Tiên', 10.742982, 106.643371, 5, 2, 63, 52, 87),
    ('HCM021', N'Phường Bình Trưng', N'Trạm Bình Trưng', 10.788765, 106.755105, 6, 2, 40, 15, 94),
    ('HCM022', N'Phường Bình Trị Đông', N'Trạm Bình Trị Đông', 10.767902, 106.609592, 6, 2, 77, 28, 80),
    ('HCM023', N'Phường Bình Tân', N'Trạm Bình Tân', 10.793665, 106.589771, 6, 2, 54, 41, 87),
    ('HCM024', N'Phường Bình Tây', N'Trạm Bình Tây', 10.74949, 106.647569, 5, 2, 31, 54, 94),
    ('HCM025', N'Phường Bình Đông', N'Trạm Bình Đông', 10.72831, 106.637965, 6, 2, 68, 17, 80),
    ('HCM026', N'Phường Bảy Hiền', N'Trạm Bảy Hiền', 10.789539, 106.647229, 6, 2, 45, 30, 87),
    ('HCM027', N'Phường Bến Cát', N'Trạm Bến Cát', 11.151419, 106.598692, 5, 2, 22, 43, 94),
    ('HCM028', N'Phường Bến Thành', N'Trạm Bến Thành', 10.770381, 106.695107, 5, 2, 59, 6, 80),
    ('HCM029', N'Phường Chánh Hiệp', N'Trạm Chánh Hiệp', 11.007737, 106.643799, 4, 2, 36, 19, 87),
    ('HCM030', N'Phường Chánh Hưng', N'Trạm Chánh Hưng', 10.745, 106.675815, 6, 2, 73, 32, 94),
    ('HCM031', N'Phường Chánh Phú Hòa', N'Trạm Chánh Phú Hòa', 11.145341, 106.670039, 4, 2, 50, 45, 80),
    ('HCM032', N'Phường Chợ Lớn', N'Trạm Chợ Lớn', 10.751817, 106.658971, 5, 2, 27, 8, 87),
    ('HCM033', N'Phường Chợ Quán', N'Trạm Chợ Quán', 10.758109, 106.680711, 5, 2, 64, 21, 94),
    ('HCM034', N'Phường Cát Lái', N'Trạm Cát Lái', 10.769879, 106.774691, 5, 2, 41, 34, 80),
    ('HCM035', N'Phường Cầu Kiệu', N'Trạm Cầu Kiệu', 10.799579, 106.685401, 5, 2, 78, 47, 87),
    ('HCM036', N'Phường Cầu Ông Lãnh', N'Trạm Cầu Ông Lãnh', 10.762975, 106.69109, 5, 2, 55, 10, 94),
    ('HCM037', N'Phường Diên Hồng', N'Trạm Diên Hồng', 10.766125, 106.66404, 5, 2, 32, 23, 80),
    ('HCM038', N'Phường Dĩ An', N'Trạm Dĩ An', 10.908048, 106.758987, 6, 2, 69, 36, 87),
    ('HCM039', N'Phường Gia Định', N'Trạm Gia Định', 10.800867, 106.697123, 6, 2, 46, 49, 94),
    ('HCM040', N'Phường Gò Vấp', N'Trạm Gò Vấp', 10.838417, 106.675343, 5, 2, 23, 12, 80),
    ('HCM041', N'Phường Hiệp Bình', N'Trạm Hiệp Bình', 10.839173, 106.725319, 6, 2, 60, 25, 87),
    ('HCM042', N'Phường Hòa Bình', N'Trạm Hòa Bình', 10.769777, 106.64438, 5, 2, 37, 38, 94),
    ('HCM043', N'Phường Hòa Hưng', N'Trạm Hòa Hưng', 10.780502, 106.669052, 5, 2, 74, 51, 80),
    ('HCM044', N'Phường Hòa Lợi', N'Trạm Hòa Lợi', 11.060485, 106.644221, 5, 2, 51, 14, 87),
    ('HCM045', N'Phường Hạnh Thông', N'Trạm Hạnh Thông', 10.820287, 106.683219, 6, 2, 28, 27, 94),
    ('HCM046', N'Phường Khánh Hội', N'Trạm Khánh Hội', 10.759858, 106.702336, 5, 2, 65, 40, 80),
    ('HCM047', N'Phường Linh Xuân', N'Trạm Linh Xuân', 10.87271, 106.764993, 6, 2, 42, 53, 87),
    ('HCM048', N'Phường Long Bình', N'Trạm Long Bình', 10.8481, 106.831423, 5, 2, 79, 16, 94),
    ('HCM049', N'Phường Long Hương', N'Trạm Long Hương', 10.50419, 107.15516, 4, 2, 56, 29, 80),
    ('HCM050', N'Phường Long Nguyên', N'Trạm Long Nguyên', 11.146983, 106.582434, 4, 2, 33, 42, 87),
    ('HCM051', N'Phường Long Phước', N'Trạm Long Phước', 10.811931, 106.859645, 4, 2, 70, 5, 94),
    ('HCM052', N'Phường Long Trường', N'Trạm Long Trường', 10.7981, 106.808385, 5, 2, 47, 18, 80),
    ('HCM053', N'Phường Lái Thiêu', N'Trạm Lái Thiêu', 10.904516, 106.699988, 5, 2, 24, 31, 87),
    ('HCM054', N'Phường Minh Phụng', N'Trạm Minh Phụng', 10.756699, 106.64658, 5, 2, 61, 44, 94),
    ('HCM055', N'Phường Nhiêu Lộc', N'Trạm Nhiêu Lộc', 10.785756, 106.67512, 5, 2, 38, 7, 80),
    ('HCM056', N'Phường Phú An', N'Trạm Phú An', 11.043726, 106.618785, 4, 2, 75, 20, 87),
    ('HCM057', N'Phường Phú Lâm', N'Trạm Phú Lâm', 10.753853, 106.631475, 5, 2, 52, 33, 94),
    ('HCM058', N'Phường Phú Lợi', N'Trạm Phú Lợi', 10.984202, 106.679964, 5, 2, 29, 46, 80),
    ('HCM059', N'Phường Phú Mỹ', N'Trạm Phú Mỹ', 10.623475, 107.05457, 5, 2, 66, 9, 87),
    ('HCM060', N'Phường Phú Nhuận', N'Trạm Phú Nhuận', 10.79545, 106.675471, 5, 2, 43, 22, 94),
    ('HCM061', N'Phường Phú Thuận', N'Trạm Phú Thuận', 10.731139, 106.735189, 5, 2, 20, 35, 80),
    ('HCM062', N'Phường Phú Thạnh', N'Trạm Phú Thạnh', 10.772031, 106.626956, 5, 2, 57, 48, 87),
    ('HCM063', N'Phường Phú Thọ', N'Trạm Phú Thọ', 10.76587, 106.654623, 5, 2, 34, 11, 94),
    ('HCM064', N'Phường Phú Thọ Hòa', N'Trạm Phú Thọ Hòa', 10.789383, 106.627313, 6, 2, 71, 24, 80),
    ('HCM065', N'Phường Phú Định', N'Trạm Phú Định', 10.723664, 106.629492, 6, 2, 48, 37, 87),
    ('HCM066', N'Phường Phước Long', N'Trạm Phước Long', 10.824553, 106.769092, 6, 2, 25, 50, 94),
    ('HCM067', N'Phường Phước Thắng', N'Trạm Phước Thắng', 10.411211, 107.156852, 4, 2, 62, 13, 80),
    ('HCM068', N'Phường Rạch Dừa', N'Trạm Rạch Dừa', 10.390917, 107.102475, 5, 2, 39, 26, 87),
    ('HCM069', N'Phường Sài Gòn', N'Trạm Sài Gòn', 10.779197, 106.699928, 4, 2, 76, 39, 94),
    ('HCM070', N'Phường Tam Bình', N'Trạm Tam Bình', 10.868618, 106.735061, 6, 2, 53, 52, 80),
    ('HCM071', N'Phường Tam Long', N'Trạm Tam Long', 10.521521, 107.206282, 4, 2, 30, 15, 87),
    ('HCM072', N'Phường Tam Thắng', N'Trạm Tam Thắng', 10.363007, 107.093078, 5, 2, 67, 28, 94),
    ('HCM073', N'Phường Thuận An', N'Trạm Thuận An', 10.946401, 106.691568, 5, 2, 44, 41, 80),
    ('HCM074', N'Phường Thuận Giao', N'Trạm Thuận Giao', 10.962082, 106.708782, 6, 2, 21, 54, 87),
    ('HCM075', N'Phường Thông Tây Hội', N'Trạm Thông Tây Hội', 10.842429, 106.656964, 6, 2, 58, 17, 94),
    ('HCM076', N'Phường Thạnh Mỹ Tây', N'Trạm Thạnh Mỹ Tây', 10.799291, 106.717844, 6, 2, 35, 30, 80),
    ('HCM077', N'Phường Thới An', N'Trạm Thới An', 10.876898, 106.666943, 6, 2, 72, 43, 87),
    ('HCM078', N'Phường Thới Hòa', N'Trạm Thới Hòa', 11.097383, 106.625689, 5, 2, 49, 6, 94),
    ('HCM079', N'Phường Thủ Dầu Một', N'Trạm Thủ Dầu Một', 10.980862, 106.653742, 5, 2, 26, 19, 80),
    ('HCM080', N'Phường Thủ Đức', N'Trạm Thủ Đức', 10.850567, 106.758529, 5, 2, 63, 32, 87),
    ('HCM081', N'Phường Trung Mỹ Tây', N'Trạm Trung Mỹ Tây', 10.859096, 106.617715, 6, 2, 40, 45, 94),
    ('HCM082', N'Phường Tân Bình', N'Trạm Tân Bình', 10.799522, 106.641282, 5, 2, 77, 8, 80),
    ('HCM083', N'Phường Tân Hiệp', N'Trạm Tân Hiệp', 11.049618, 106.757557, 6, 2, 54, 21, 87),
    ('HCM084', N'Phường Tân Hòa', N'Trạm Tân Hòa', 10.781625, 106.655123, 5, 2, 31, 34, 94),
    ('HCM085', N'Phường Tân Hưng', N'Trạm Tân Hưng', 10.739937, 106.703426, 6, 2, 68, 47, 80),
    ('HCM086', N'Phường Tân Hải', N'Trạm Tân Hải', 10.499981, 107.100426, 4, 2, 45, 10, 87),
    ('HCM087', N'Phường Tân Khánh', N'Trạm Tân Khánh', 11.005425, 106.720461, 6, 2, 22, 23, 94),
    ('HCM088', N'Phường Tân Mỹ', N'Trạm Tân Mỹ', 10.725808, 106.723813, 5, 2, 59, 36, 80),
    ('HCM089', N'Phường Tân Phú', N'Trạm Tân Phú', 10.776189, 106.638414, 5, 2, 36, 49, 87),
    ('HCM090', N'Phường Tân Phước', N'Trạm Tân Phước', 10.545058, 107.071755, 4, 2, 73, 12, 94),
    ('HCM091', N'Phường Tân Sơn', N'Trạm Tân Sơn', 10.823354, 106.635729, 5, 2, 50, 25, 80),
    ('HCM092', N'Phường Tân Sơn Hòa', N'Trạm Tân Sơn Hòa', 10.802305, 106.666013, 5, 2, 27, 38, 87),
    ('HCM093', N'Phường Tân Sơn Nhì', N'Trạm Tân Sơn Nhì', 10.800892, 106.624575, 5, 2, 64, 51, 94),
    ('HCM094', N'Phường Tân Sơn Nhất', N'Trạm Tân Sơn Nhất', 10.797911, 106.658574, 5, 2, 41, 14, 80),
    ('HCM095', N'Phường Tân Thuận', N'Trạm Tân Thuận', 10.752516, 106.728378, 6, 2, 78, 27, 87),
    ('HCM096', N'Phường Tân Thành', N'Trạm Tân Thành', 10.642345, 107.122403, 4, 2, 55, 40, 94),
    ('HCM097', N'Phường Tân Thới Hiệp', N'Trạm Tân Thới Hiệp', 10.877128, 106.640985, 6, 2, 32, 53, 80),
    ('HCM098', N'Phường Tân Tạo', N'Trạm Tân Tạo', 10.747748, 106.58605, 5, 2, 69, 16, 87),
    ('HCM099', N'Phường Tân Uyên', N'Trạm Tân Uyên', 11.060063, 106.797519, 5, 2, 46, 29, 94),
    ('HCM100', N'Phường Tân Đông Hiệp', N'Trạm Tân Đông Hiệp', 10.936482, 106.765625, 5, 2, 23, 42, 80),
    ('HCM101', N'Phường Tân Định', N'Trạm Tân Định', 10.790563, 106.69446, 4, 2, 60, 5, 87),
    ('HCM102', N'Phường Tây Nam', N'Trạm Tây Nam', 11.129202, 106.523816, 4, 2, 37, 18, 94),
    ('HCM103', N'Phường Tây Thạnh', N'Trạm Tây Thạnh', 10.813035, 106.622728, 5, 2, 74, 31, 80),
    ('HCM104', N'Phường Tăng Nhơn Phú', N'Trạm Tăng Nhơn Phú', 10.844927, 106.786429, 6, 2, 51, 44, 87),
    ('HCM105', N'Phường Vĩnh Hội', N'Trạm Vĩnh Hội', 10.756139, 106.693623, 5, 2, 28, 7, 94),
    ('HCM106', N'Phường Vĩnh Tân', N'Trạm Vĩnh Tân', 11.113783, 106.707158, 5, 2, 65, 20, 80),
    ('HCM107', N'Phường Vũng Tàu', N'Trạm Vũng Tàu', 10.348189, 107.075335, 5, 2, 42, 33, 87),
    ('HCM108', N'Phường Vườn Lài', N'Trạm Vườn Lài', 10.766727, 106.673824, 5, 2, 79, 46, 94),
    ('HCM109', N'Phường Xuân Hòa', N'Trạm Xuân Hòa', 10.782405, 106.689533, 4, 2, 56, 9, 80),
    ('HCM110', N'Phường Xóm Chiếu', N'Trạm Xóm Chiếu', 10.760195, 106.712091, 4, 2, 33, 22, 87),
    ('HCM111', N'Phường Đông Hòa', N'Trạm Đông Hòa', 10.891934, 106.798521, 6, 2, 70, 35, 94),
    ('HCM112', N'Phường Đông Hưng Thuận', N'Trạm Đông Hưng Thuận', 10.835914, 106.622198, 6, 2, 47, 48, 80),
    ('HCM113', N'Phường Đức Nhuận', N'Trạm Đức Nhuận', 10.805961, 106.678489, 5, 2, 24, 11, 87),
    ('HCM114', N'Xã An Long', N'Trạm An Long', 11.326014, 106.689614, 4, 1, 61, 24, 94),
    ('HCM115', N'Xã An Nhơn Tây', N'Trạm An Nhơn Tây', 11.088628, 106.514023, 4, 1, 38, 37, 80),
    ('HCM116', N'Xã An Thới Đông', N'Trạm An Thới Đông', 10.503238, 106.80931, 4, 1, 75, 50, 87),
    ('HCM117', N'Xã Bà Điểm', N'Trạm Bà Điểm', 10.840268, 106.599091, 4, 1, 52, 13, 94),
    ('HCM118', N'Xã Bàu Bàng', N'Trạm Bàu Bàng', 11.273467, 106.605727, 4, 1, 29, 26, 80),
    ('HCM119', N'Xã Bàu Lâm', N'Trạm Bàu Lâm', 10.737198, 107.41825, 4, 1, 66, 39, 87),
    ('HCM120', N'Xã Bình Chánh', N'Trạm Bình Chánh', 10.663868, 106.570341, 4, 1, 43, 52, 94),
    ('HCM121', N'Xã Bình Châu', N'Trạm Bình Châu', 10.578747, 107.539966, 4, 1, 20, 15, 80),
    ('HCM122', N'Xã Bình Giã', N'Trạm Bình Giã', 10.679122, 107.287064, 4, 1, 57, 28, 87),
    ('HCM123', N'Xã Bình Hưng', N'Trạm Bình Hưng', 10.719308, 106.655522, 4, 1, 34, 41, 94),
    ('HCM124', N'Xã Bình Khánh', N'Trạm Bình Khánh', 10.643461, 106.787373, 4, 1, 71, 54, 80),
    ('HCM125', N'Xã Bình Lợi', N'Trạm Bình Lợi', 10.754469, 106.518846, 4, 1, 48, 17, 87),
    ('HCM126', N'Xã Bình Mỹ', N'Trạm Bình Mỹ', 10.980166, 106.61016, 4, 1, 25, 30, 94),
    ('HCM127', N'Xã Bắc Tân Uyên', N'Trạm Bắc Tân Uyên', 11.17111, 106.863495, 4, 1, 62, 43, 80),
    ('HCM128', N'Xã Châu Pha', N'Trạm Châu Pha', 10.580711, 107.133381, 4, 1, 39, 6, 87),
    ('HCM129', N'Xã Châu Đức', N'Trạm Châu Đức', 10.727833, 107.213418, 4, 1, 76, 19, 94),
    ('HCM130', N'Xã Cần Giờ', N'Trạm Cần Giờ', 10.445309, 106.898204, 4, 1, 53, 32, 80),
    ('HCM131', N'Xã Củ Chi', N'Trạm Củ Chi', 10.961816, 106.533537, 4, 1, 30, 45, 87),
    ('HCM132', N'Xã Dầu Tiếng', N'Trạm Dầu Tiếng', 11.330768, 106.403026, 4, 1, 67, 8, 94),
    ('HCM133', N'Xã Hiệp Phước', N'Trạm Hiệp Phước', 10.635124, 106.751054, 4, 1, 44, 21, 80),
    ('HCM134', N'Xã Hòa Hiệp', N'Trạm Hòa Hiệp', 10.70801, 107.495491, 4, 1, 21, 34, 87),
    ('HCM135', N'Xã Hòa Hội', N'Trạm Hòa Hội', 10.626766, 107.425983, 4, 1, 58, 47, 94),
    ('HCM136', N'Xã Hóc Môn', N'Trạm Hóc Môn', 10.886046, 106.592713, 4, 1, 35, 10, 80),
    ('HCM137', N'Xã Hưng Long', N'Trạm Hưng Long', 10.650447, 106.624699, 4, 1, 72, 23, 87),
    ('HCM138', N'Xã Hồ Tràm', N'Trạm Hồ Tràm', 10.524228, 107.397221, 4, 1, 49, 36, 94),
    ('HCM139', N'Xã Kim Long', N'Trạm Kim Long', 10.699198, 107.245543, 4, 1, 26, 49, 80),
    ('HCM140', N'Xã Long Hòa', N'Trạm Long Hòa', 11.327494, 106.50909, 4, 1, 63, 12, 87),
    ('HCM141', N'Xã Long Hải', N'Trạm Long Hải', 10.403945, 107.230755, 4, 1, 40, 25, 94),
    ('HCM142', N'Xã Long Sơn', N'Trạm Long Sơn', 10.448727, 107.102807, 4, 1, 77, 38, 80),
    ('HCM143', N'Xã Long Điền', N'Trạm Long Điền', 10.485111, 107.211922, 4, 1, 54, 51, 87),
    ('HCM144', N'Xã Minh Thạnh', N'Trạm Minh Thạnh', 11.443833, 106.465552, 4, 1, 31, 14, 94),
    ('HCM145', N'Xã Nghĩa Thành', N'Trạm Nghĩa Thành', 10.583229, 107.263699, 4, 1, 68, 27, 80),
    ('HCM146', N'Xã Ngãi Giao', N'Trạm Ngãi Giao', 10.647135, 107.245796, 4, 1, 45, 40, 87),
    ('HCM147', N'Xã Nhuận Đức', N'Trạm Nhuận Đức', 11.029586, 106.498555, 4, 1, 22, 53, 94),
    ('HCM148', N'Xã Nhà Bè', N'Trạm Nhà Bè', 10.695314, 106.714855, 4, 1, 59, 16, 80),
    ('HCM149', N'Xã Phú Giáo', N'Trạm Phú Giáo', 11.307144, 106.860798, 4, 1, 36, 29, 87),
    ('HCM150', N'Xã Phú Hòa Đông', N'Trạm Phú Hòa Đông', 10.988841, 106.556149, 4, 1, 73, 42, 94),
    ('HCM151', N'Xã Phước Hòa', N'Trạm Phước Hòa', 11.253536, 106.773539, 4, 1, 50, 5, 80),
    ('HCM152', N'Xã Phước Hải', N'Trạm Phước Hải', 10.425799, 107.292124, 4, 1, 27, 18, 87),
    ('HCM153', N'Xã Phước Thành', N'Trạm Phước Thành', 11.385163, 106.751537, 4, 1, 64, 31, 94),
    ('HCM154', N'Xã Thanh An', N'Trạm Thanh An', 11.247937, 106.431455, 4, 1, 41, 44, 80),
    ('HCM155', N'Xã Thái Mỹ', N'Trạm Thái Mỹ', 11.036558, 106.434706, 4, 1, 78, 7, 87),
    ('HCM156', N'Xã Thường Tân', N'Trạm Thường Tân', 11.10485, 106.919435, 4, 1, 55, 20, 94),
    ('HCM157', N'Xã Thạnh An', N'Trạm Thạnh An', 10.538808, 106.976827, 4, 1, 32, 33, 80),
    ('HCM158', N'Xã Trừ Văn Thố', N'Trạm Trừ Văn Thố', 11.339996, 106.592951, 4, 1, 69, 46, 87),
    ('HCM159', N'Xã Tân An Hội', N'Trạm Tân An Hội', 10.970285, 106.465136, 4, 1, 46, 9, 94),
    ('HCM160', N'Xã Tân Nhựt', N'Trạm Tân Nhựt', 10.69806, 106.570267, 4, 1, 23, 22, 80),
    ('HCM161', N'Xã Tân Vĩnh Lộc', N'Trạm Tân Vĩnh Lộc', 10.786921, 106.554303, 4, 1, 60, 35, 87),
    ('HCM162', N'Xã Vĩnh Lộc', N'Trạm Vĩnh Lộc', 10.819553, 106.550681, 4, 1, 37, 48, 94),
    ('HCM163', N'Xã Xuyên Mộc', N'Trạm Xuyên Mộc', 10.549837, 107.459773, 4, 1, 74, 11, 80),
    ('HCM164', N'Xã Xuân Sơn', N'Trạm Xuân Sơn', 10.617251, 107.332478, 4, 1, 51, 24, 87),
    ('HCM165', N'Xã Xuân Thới Sơn', N'Trạm Xuân Thới Sơn', 10.887954, 106.556926, 4, 1, 28, 37, 94),
    ('HCM166', N'Xã Đông Thạnh', N'Trạm Đông Thạnh', 10.898195, 106.636145, 4, 1, 65, 50, 80),
    ('HCM167', N'Xã Đất Đỏ', N'Trạm Đất Đỏ', 10.489921, 107.269661, 4, 1, 42, 13, 87),
    ('HCM168', N'Đặc khu Côn Đảo', N'Trạm Côn Đảo', 8.685508, 106.606725, 4, 1, 79, 26, 94);

BEGIN TRANSACTION;
DECLARE @now datetime2 = SYSUTCDATETIME();

-- 0. Gộp trạm mang tên cũ vào trạm phường (mỗi phường chỉ gộp một trạm cũ).
--    Tên cũ: "Trạm <Phường/Xã ...>" và 4 trạm demo đời đầu "Trạm Demo A-D".
DECLARE @L TABLE (code varchar(10) NOT NULL, legacy nvarchar(200) NOT NULL, prio int NOT NULL);
INSERT @L (code, legacy, prio) SELECT code, N'Trạm ' + ward, 1 FROM @W;
INSERT @L (code, legacy, prio)
SELECT w.code, d.legacy, 2
FROM (VALUES (N'Phường Bến Thành', N'Trạm Demo A'), (N'Phường Thủ Đức', N'Trạm Demo B'),
             (N'Phường Chợ Lớn', N'Trạm Demo C'), (N'Phường Bình Thạnh', N'Trạm Demo D')) d(ward, legacy)
JOIN @W w ON w.ward = d.ward;

WITH c AS (
    SELECT s.id, l.code, ROW_NUMBER() OVER (PARTITION BY l.code ORDER BY l.prio, s.id) AS rn
    FROM dbo.stations s JOIN @L l ON s.name = l.legacy)
UPDATE s
SET name = w.name, latitude = w.lat, longitude = w.lon, capacity = w.capacity,
    address = w.ward + N', Thành phố Hồ Chí Minh'
FROM dbo.stations s
JOIN c ON c.id = s.id AND c.rn = 1
JOIN @W w ON w.code = c.code
WHERE NOT EXISTS (SELECT 1 FROM dbo.stations x WHERE x.name = w.name);

-- 1. Trạm còn thiếu.
INSERT dbo.stations (id, name, latitude, longitude, capacity, address, status)
SELECT NEWID(), w.name, w.lat, w.lon, w.capacity, w.ward + N', Thành phố Hồ Chí Minh', 'ACTIVE'
FROM @W w
WHERE NOT EXISTS (SELECT 1 FROM dbo.stations s WHERE s.name = w.name);

DECLARE @S TABLE (code varchar(10) PRIMARY KEY, station_id uniqueidentifier NOT NULL);
INSERT @S (code, station_id)
SELECT w.code, MIN(CONVERT(char(36), s.id))
FROM @W w JOIN dbo.stations s ON s.name = w.name
GROUP BY w.code;

-- 2. Thiết bị sạc: 4 thiết bị cho trạm chưa có thiết bị nào (trạm demo cũ đã có thiết bị thì giữ nguyên).
DECLARE @F TABLE (code varchar(10) PRIMARY KEY);
INSERT @F (code)
SELECT s.code FROM @S s
WHERE NOT EXISTS (SELECT 1 FROM dbo.charging_devices d WHERE d.station_id = s.station_id);

INSERT dbo.charging_devices (id, station_id, code, maintenance, drone_id, charge_started_at, start_percent, target_percent, last_heartbeat_at)
SELECT NEWID(), s.station_id, s.code + '-0' + CAST(n.n AS varchar(1)), 0, NULL, NULL, NULL, 100, @now
FROM @S s JOIN @F f ON f.code = s.code CROSS JOIN (VALUES (1), (2), (3), (4)) n(n);

-- 3. Drone: drone 1 đang sạc, drone 2 (chỉ phường) đỗ sẵn.
INSERT dbo.drones (id, code, battery_percent, status, station_id)
SELECT NEWID(), 'DR-' + s.code + '-1', w.start_pct, 'CHARGING', s.station_id
FROM @S s JOIN @W w ON w.code = s.code JOIN @F f ON f.code = s.code
WHERE NOT EXISTS (SELECT 1 FROM dbo.drones d WHERE d.code = 'DR-' + s.code + '-1');

INSERT dbo.drones (id, code, battery_percent, status, station_id)
SELECT NEWID(), 'DR-' + s.code + '-2', w.idle_pct, 'IDLE', s.station_id
FROM @S s JOIN @W w ON w.code = s.code JOIN @F f ON f.code = s.code
WHERE w.drones >= 2 AND NOT EXISTS (SELECT 1 FROM dbo.drones d WHERE d.code = 'DR-' + s.code + '-2');

-- 4. Cắm drone 1 vào thiết bị 01 nếu thiết bị đang trống và drone chưa cắm ở đâu.
UPDATE d
SET drone_id = dr.id, start_percent = w.start_pct, target_percent = 100,
    charge_started_at = DATEADD(minute, -w.charge_min, @now)
FROM dbo.charging_devices d
JOIN @S s ON d.station_id = s.station_id AND d.code = s.code + '-01'
JOIN @F f ON f.code = s.code
JOIN @W w ON w.code = s.code
JOIN dbo.drones dr ON dr.code = 'DR-' + s.code + '-1'
WHERE d.drone_id IS NULL AND dr.status = 'CHARGING'
  AND NOT EXISTS (SELECT 1 FROM dbo.charging_devices x WHERE x.drone_id = dr.id);

-- 5. Nhân viên demo thấy đơn ở mọi trạm phường (bỏ qua nếu không có tài khoản demo).
INSERT dbo.staff_station_assignments (id, staff_id, station_id, assigned_at)
SELECT NEWID(), u.id, s.station_id, @now
FROM dbo.users u CROSS JOIN @S s
WHERE u.email IN (N'dispatcher@demo.local', N'operator@demo.local', N'manager@demo.local')
  AND NOT EXISTS (SELECT 1 FROM dbo.staff_station_assignments a WHERE a.staff_id = u.id AND a.station_id = s.station_id);

COMMIT TRANSACTION;

-- Kiểm tra: số trạm phường, thiết bị sạc và drone đã có.
SELECT (SELECT COUNT(*) FROM @S) AS ward_stations,
       (SELECT COUNT(*) FROM dbo.charging_devices d JOIN @S s ON s.station_id = d.station_id) AS chargers,
       (SELECT COUNT(*) FROM dbo.drones d JOIN @S s ON s.station_id = d.station_id) AS drones;
