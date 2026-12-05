package com.scentstation.identity.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.stereotype.Component;

/**
 * Lets a new MySQL schema bootstrap normally and limits upgrades of existing
 * Identity schemas to the additive pending-approval migration.
 */
@Component
// TV1 mở rộng: Realization của HibernatePropertiesCustomizer; phụ thuộc DataSource để kiểm tra/migration schema có điều kiện, không phải quan hệ Entity.
public class PendingApprovalSchemaMigration implements HibernatePropertiesCustomizer {
    private static final String SCHEMA_MODE = "hibernate.hbm2ddl.auto";
    private static final String TABLES = """
        SELECT COUNT(*) FROM information_schema.tables
        WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
        """;
    private static final String USERS = TABLES + " AND table_name = 'users'";
    private static final String COLUMN = """
        SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'pending_approval'
        """;
    private static final String OPEN_REQUEST = """
        SELECT EXISTS (
          SELECT 1 FROM identity_audit_events event
          JOIN users account ON event.target_id = CAST(account.id AS CHAR)
          WHERE event.target_type = 'USER'
            AND event.action IN ('STAFF_REGISTRATION_REQUESTED', 'STAFF_ROLE_REQUEST_SUBMITTED')
            AND NOT EXISTS (
              SELECT 1 FROM identity_audit_events later
              WHERE later.target_type = event.target_type AND later.target_id = event.target_id
                AND later.id > event.id
                AND later.action IN ('STAFF_REGISTRATION_REQUESTED', 'STAFF_ROLE_REQUEST_SUBMITTED',
                                     'STAFF_REGISTRATION_APPROVED', 'STAFF_REGISTRATION_REJECTED')
            )
        )
        """;
    private static final String LOCK_KEY = "'scentstation.identity.pending_approval.v1'";

    private final DataSource dataSource;

    public PendingApprovalSchemaMigration(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void customize(Map<String, Object> properties) {
        if (!"update".equals(properties.get(SCHEMA_MODE))) return;
        try (Connection connection = dataSource.getConnection()) {
            if (scalar(connection, USERS) == 0) {
                if (scalar(connection, TABLES) != 0) {
                    throw new IllegalStateException("Identity schema is nonempty but missing the users table");
                }
                return;
            }
            if (scalar(connection, COLUMN) == 0) migrate(connection);
            // Existing databases must report other drift instead of applying unrelated Hibernate DDL.
            properties.put(SCHEMA_MODE, "validate");
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not verify or migrate the Identity schema", ex);
        }
    }

    private void migrate(Connection connection) throws SQLException {
        if (scalar(connection, "SELECT GET_LOCK(" + LOCK_KEY + ", 15)") != 1) {
            throw new IllegalStateException("Could not lock the Identity schema for migration");
        }
        try {
            if (scalar(connection, COLUMN) != 0) return;
            if (scalar(connection, OPEN_REQUEST) != 0) {
                throw new IllegalStateException("Legacy audit contains unresolved staff requests. Review them before migration");
            }
            int lockWait = scalar(connection, "SELECT @@SESSION.lock_wait_timeout");
            try (var statement = connection.createStatement()) {
                statement.execute("SET SESSION lock_wait_timeout = 15");
                try {
                    statement.execute("ALTER TABLE users ADD COLUMN pending_approval BIT(1) NOT NULL DEFAULT 0");
                } finally {
                    statement.execute("SET SESSION lock_wait_timeout = " + lockWait);
                }
            }
        } finally {
            scalar(connection, "SELECT RELEASE_LOCK(" + LOCK_KEY + ")");
        }
    }

    private static int scalar(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            if (!result.next()) throw new SQLException("Schema query returned no result");
            return result.getInt(1);
        }
    }
}
