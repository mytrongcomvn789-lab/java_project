package com.smartdrone.infrastructure.persistence;

import java.sql.Connection;
import java.sql.Statement;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * ddl-auto=update chỉ THÊM cột/bảng, không sửa ràng buộc có sẵn. Lớp này vá những thay đổi schema mà
 * update không tự làm được trên SQL Server (H2 test tạo bảng mới nên không cần). Mỗi lệnh đều kiểm tra
 * trước nên chạy lại bao nhiêu lần cũng an toàn.
 *
 * <p>delivery_confirmations: thêm cách xác nhận PHONE (4 số cuối SĐT người nhận) nên
 * challenge_id được phép null, bỏ unique trên challenge_id, và ràng buộc method nhận thêm 'PHONE'.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SqlServerSchemaPatch implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SqlServerSchemaPatch.class);

    private static final String DELIVERY_CONFIRMATION_PHONE = """
            IF OBJECT_ID(N'delivery_confirmations', N'U') IS NOT NULL
            BEGIN
              DECLARE @sql nvarchar(max) = N'';
              SELECT @sql += N'ALTER TABLE delivery_confirmations DROP CONSTRAINT ' + QUOTENAME(cc.name) + N';'
                FROM sys.check_constraints cc
                JOIN sys.columns c ON c.object_id = cc.parent_object_id AND c.column_id = cc.parent_column_id
               WHERE cc.parent_object_id = OBJECT_ID(N'delivery_confirmations')
                 AND c.name = N'method' AND cc.definition NOT LIKE N'%PHONE%';
              SELECT @sql += N'ALTER TABLE delivery_confirmations DROP CONSTRAINT ' + QUOTENAME(kc.name) + N';'
                FROM sys.key_constraints kc
               WHERE kc.parent_object_id = OBJECT_ID(N'delivery_confirmations')
                 AND kc.name = N'uq_delivery_confirmation_challenge';
              IF EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'delivery_confirmations')
                            AND name = N'challenge_id' AND is_nullable = 0)
                SET @sql += N'ALTER TABLE delivery_confirmations ALTER COLUMN challenge_id uniqueidentifier NULL;';
              IF @sql <> N'' EXEC sp_executesql @sql;
              IF NOT EXISTS (SELECT 1 FROM sys.check_constraints cc
                               JOIN sys.columns c ON c.object_id = cc.parent_object_id AND c.column_id = cc.parent_column_id
                              WHERE cc.parent_object_id = OBJECT_ID(N'delivery_confirmations') AND c.name = N'method')
                ALTER TABLE delivery_confirmations ADD CONSTRAINT ck_delivery_confirmation_method
                  CHECK (method IN ('OTP', 'QR', 'PHONE'));
            END
            """;

    private static final String DRONE_ASSIGNMENT_ROUTE = """
            IF OBJECT_ID(N'drone_assignments', N'U') IS NOT NULL
               AND COL_LENGTH(N'drone_assignments', N'route_waypoints') IS NULL
              ALTER TABLE drone_assignments ADD route_waypoints varchar(8000) NULL;
            """;

    private final DataSource dataSource;

    public SqlServerSchemaPatch(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            if (!c.getMetaData().getDatabaseProductName().toLowerCase().contains("sql server")) return;
            try (Statement st = c.createStatement()) {
                st.execute(DELIVERY_CONFIRMATION_PHONE);
                st.execute(DRONE_ASSIGNMENT_ROUTE);
            }
            log.info("Đã kiểm tra / vá schema delivery_confirmations và drone_assignments");
        }
    }
}
