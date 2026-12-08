-- SQL Server: đổi các cột chứa tiếng Việt từ varchar sang nvarchar. Chạy một lần; chạy lại vẫn an toàn.
--
-- varchar không lưu được dấu tiếng Việt (bị thành '?'), và khi entity đã khai báo @Nationalized mà cột còn varchar,
-- đọc dữ liệu báo lỗi "The conversion from varchar to NCHAR is unsupported" (backend không khởi động / không đăng nhập được).
-- Hibernate ddl-auto=update không đổi kiểu cột đã có, nên DB tạo trước khi thêm @Nationalized cần script này:
--   users.full_name                (@Nationalized từ commit d0d27e1, 22/11)
--   order_status_history.reason    (lý do từ chối / thất bại)
--   permissions.group_name, label  (danh mục quyền; backend tự ghi lại nhãn đúng khi khởi động)
--   system_settings.description    (mô tả cấu hình; backend tự ghi lại khi khởi động)
--   audit_logs.detail              (mô tả thao tác)
-- Dữ liệu đã bị lưu thành '?' trước đây không tự khôi phục: tên người dùng sửa lại ở trang Hồ sơ.
--
-- Chạy bằng sqlcmd thì thêm -f 65001 để đọc đúng file UTF-8.
SET XACT_ABORT ON;

DECLARE @C TABLE (tbl sysname, col sysname, len int, nullable bit);
INSERT @C (tbl, col, len, nullable) VALUES
    (N'users', N'full_name', 150, 0),
    (N'order_status_history', N'reason', 500, 1),
    (N'permissions', N'group_name', 80, 0),
    (N'permissions', N'label', 150, 0),
    (N'system_settings', N'description', 500, 1),
    (N'audit_logs', N'detail', 1000, 1);

DECLARE @sql nvarchar(max) = N'';
SELECT @sql += N'ALTER TABLE dbo.' + QUOTENAME(c.tbl) + N' ALTER COLUMN ' + QUOTENAME(c.col)
             + N' nvarchar(' + CAST(c.len AS nvarchar(10)) + N')' + CASE c.nullable WHEN 1 THEN N' NULL' ELSE N' NOT NULL' END + N';' + CHAR(10)
FROM @C c
JOIN sys.columns sc ON sc.object_id = OBJECT_ID(N'dbo.' + c.tbl) AND sc.name = c.col
JOIN sys.types t ON t.user_type_id = sc.user_type_id
WHERE t.name = N'varchar';

IF @sql <> N''
BEGIN
    PRINT @sql;
    BEGIN TRANSACTION;
    EXEC sp_executesql @sql;
    COMMIT TRANSACTION;
END
ELSE
    PRINT N'Các cột đã là nvarchar, không cần đổi.';
