package com.scentstation.identity.migration;

import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.stereotype.Component;

@Component
public class RoleCollectionMigration implements HibernatePropertiesCustomizer {
    private static final String LOCK = "'scentstation.identity.role_collection.v1'";
    private static final String LEGACY_ROLE_EXISTS = """
        SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'role'
        """;
    private static final String BACKFILL = """
        INSERT INTO user_roles (user_id, role_name)
        SELECT u.id, u.role FROM users u
        WHERE u.role IN ('PLATFORM_SUPER_ADMIN', 'BRAND_ADMIN', 'OPERATIONS_MANAGER',
                         'TECHNICIAN', 'INVENTORY_STAFF', 'CUSTOMER')
          AND NOT EXISTS (SELECT 1 FROM user_roles r WHERE r.user_id = u.id)
        """;
    private final DataSource dataSource;

    public RoleCollectionMigration(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void customize(Map<String, Object> properties) {
        Object mode = properties.get("hibernate.hbm2ddl.auto");
        if (!"update".equals(mode) && !"validate".equals(mode)) return;
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            try (var columns = statement.executeQuery(LEGACY_ROLE_EXISTS)) {
                if (!columns.next() || columns.getInt(1) == 0) return;
            }
            try (var lock = statement.executeQuery("SELECT GET_LOCK(" + LOCK + ", 15)")) {
                if (!lock.next() || lock.getInt(1) != 1) {
                    throw new IllegalStateException("Could not lock Identity role backfill");
                }
            }
            try {
                statement.executeUpdate(BACKFILL);
            } finally {
                try (var ignored = statement.executeQuery("SELECT RELEASE_LOCK(" + LOCK + ")")) {
                    // Closing the result also releases its statement resources.
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not backfill Identity role collection", ex);
        }
    }
}
