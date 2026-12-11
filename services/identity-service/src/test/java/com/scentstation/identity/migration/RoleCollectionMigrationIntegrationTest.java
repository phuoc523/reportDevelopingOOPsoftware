package com.scentstation.identity.migration;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "TV1_TEST_MYSQL_URL", matches = "jdbc:mysql://.+")
class RoleCollectionMigrationIntegrationTest {
    @Test
    void preservesLegacyAccountsAndBackfillsOnlyPreviouslyEffectiveRoles() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("TV1_TEST_MYSQL_URL"),
            System.getenv("TV1_TEST_MYSQL_USER"), System.getenv("TV1_TEST_MYSQL_PASSWORD"));
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            assertEquals("tv1_role_fixture", connection.getCatalog());
            statement.execute("CREATE TABLE users (id BIGINT PRIMARY KEY, tenant_id BIGINT, role VARCHAR(40) NOT NULL)");
            statement.execute("""
                CREATE TABLE user_roles (user_id BIGINT NOT NULL, role_name VARCHAR(48) NOT NULL,
                    UNIQUE KEY (user_id, role_name), FOREIGN KEY (user_id) REFERENCES users(id))
                """);
            statement.executeUpdate("""
                INSERT INTO users VALUES (1, 2, 'ADMIN'), (2, 2, 'STAFF'), (3, NULL, 'PLATFORM_SUPER_ADMIN'),
                (4, 2, 'BRAND_ADMIN'), (5, 2, 'OPERATIONS_MANAGER'), (6, 2, 'TECHNICIAN'),
                (7, 2, 'INVENTORY_STAFF'), (8, NULL, 'CUSTOMER'), (9, 2, 'BRAND_ADMIN')
                """);
            statement.executeUpdate("INSERT INTO user_roles VALUES (2, 'STAFF'), (9, 'TECHNICIAN'), (9, 'INVENTORY_STAFF')");
            statement.execute("CREATE TABLE user_permission_grants (user_id BIGINT, permission_name VARCHAR(64))");
            statement.execute("CREATE TABLE user_location_scopes (user_id BIGINT, location_id BIGINT)");
            statement.execute("CREATE TABLE user_machine_scopes (user_id BIGINT, machine_id BIGINT)");
            statement.executeUpdate("INSERT INTO user_permission_grants VALUES (1,'MACHINE_READ'),(2,'CATALOG_READ'),(9,'MACHINE_CONFIGURE')");
            statement.executeUpdate("INSERT INTO user_location_scopes VALUES (2, 4), (9, 5)");
            statement.executeUpdate("INSERT INTO user_machine_scopes VALUES (1, 10), (9, 11)");
            var grants = rows(statement, "SELECT user_id, permission_name FROM user_permission_grants ORDER BY user_id");
            var locations = rows(statement, "SELECT user_id, location_id FROM user_location_scopes ORDER BY user_id");
            var machines = rows(statement, "SELECT user_id, machine_id FROM user_machine_scopes ORDER BY user_id");
            var accounts = rows(statement, "SELECT id, tenant_id, role FROM users ORDER BY id");
            var migration = new RoleCollectionMigration(source);
            var configuration = Map.<String, Object>of("hibernate.hbm2ddl.auto", "validate");
            migration.customize(configuration);
            migration.customize(configuration);
            assertEquals(accounts, rows(statement, "SELECT id, tenant_id, role FROM users ORDER BY id"));
            assertEquals(grants, rows(statement, "SELECT user_id, permission_name FROM user_permission_grants ORDER BY user_id"));
            assertEquals(locations, rows(statement, "SELECT user_id, location_id FROM user_location_scopes ORDER BY user_id"));
            assertEquals(machines, rows(statement, "SELECT user_id, machine_id FROM user_machine_scopes ORDER BY user_id"));
            assertEquals(9, scalar(statement, "SELECT COUNT(*) FROM users"));
            assertEquals(9, scalar(statement, "SELECT COUNT(*) FROM user_roles"));
            assertEquals(0, scalar(statement, "SELECT COUNT(*) FROM user_roles WHERE user_id = 1"));
            assertEquals(1, scalar(statement, "SELECT COUNT(*) FROM user_roles WHERE user_id = 2 AND role_name = 'STAFF'"));
            assertEquals(2, scalar(statement, "SELECT COUNT(*) FROM user_roles WHERE user_id = 9"));
            assertEquals(0, scalar(statement, "SELECT COUNT(*) FROM user_roles WHERE user_id = 9 AND role_name = 'BRAND_ADMIN'"));
            assertEquals(6, scalar(statement, "SELECT COUNT(DISTINCT role_name) FROM user_roles WHERE user_id BETWEEN 3 AND 8"));
        }
    }

    private static java.util.List<java.util.List<String>> rows(java.sql.Statement statement, String sql)
            throws java.sql.SQLException {
        try (var result = statement.executeQuery(sql)) {
            var values = new java.util.ArrayList<java.util.List<String>>();
            while (result.next()) {
                var row = new java.util.ArrayList<String>();
                for (int column = 1; column <= result.getMetaData().getColumnCount(); column++) {
                    row.add(result.getString(column));
                }
                values.add(row);
            }
            return values;
        }
    }

    private static int scalar(java.sql.Statement statement, String sql) throws Exception {
        try (var rows = statement.executeQuery(sql)) {
            if (!rows.next()) throw new IllegalStateException("Missing fixture result");
            return rows.getInt(1);
        }
    }
}
