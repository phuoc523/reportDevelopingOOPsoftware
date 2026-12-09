package com.scentstation.identity.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.scentstation.identity.dto.response.AccountResponse;
import com.scentstation.identity.entity.AuditEvent;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.Tenant;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.security.rbac.Permission;
import java.sql.DriverManager;
import java.util.Set;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "TV1_TEST_QUERY_MYSQL_URL", matches = "jdbc:mysql://.+")
class UserQueryCountIntegrationTest {
    @Test
    void eagerCollectionsAreBatchFetchedAndCanBeMappedOutsideTheTransaction() throws Exception {
        String url = System.getenv("TV1_TEST_QUERY_MYSQL_URL");
        String username = System.getenv("TV1_TEST_MYSQL_USER");
        String password = System.getenv("TV1_TEST_MYSQL_PASSWORD");
        try (var connection = DriverManager.getConnection(url, username, password)) {
            assertEquals("tv1_query_fixture", connection.getCatalog());
            try (var tables = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
                assertTrue(!tables.next(), "Query-count fixture must begin with an empty schema");
            }
        }

        try (var factory = new Configuration()
                .addAnnotatedClass(User.class)
                .addAnnotatedClass(Tenant.class)
                .addAnnotatedClass(AuditEvent.class)
                .setProperty("hibernate.connection.url", url)
                .setProperty("hibernate.connection.username", username)
                .setProperty("hibernate.connection.password", password)
                .setProperty("hibernate.hbm2ddl.auto", "update")
                .setProperty("hibernate.generate_statistics", "true")
                .buildSessionFactory()) {
            factory.inTransaction(session -> {
                var tenant = new Tenant("query-fixture", "Query fixture");
                session.persist(tenant);
                for (int i = 0; i < 65; i++) {
                    var user = new User("fixture-" + i, "fixture-" + i + "@example.test", "fixture", "Fixture", Role.TECHNICIAN);
                    user.setTenantId(tenant.getId());
                    user.setPermissionGrants(Set.of(Permission.MACHINE_READ));
                    user.setLocationIds(Set.of(7L));
                    user.setMachineIds(Set.of(11L));
                    session.persist(user);
                }
            });

            long one = selectPage(factory, 1);
            long twentyFive = selectPage(factory, 25);
            long sixtyFive = selectPage(factory, 65);
            System.out.printf("TV1_QUERY_COUNT page1=%d page25=%d page65=%d%n", one, twentyFive, sixtyFive);
            assertTrue(twentyFive <= 10, "A page smaller than batch size must avoid one query per user");
            assertTrue(sixtyFive <= 18, "A larger page must load collections in bounded batches");
        }
    }

    private long selectPage(SessionFactory factory, int limit) {
        var statistics = factory.getStatistics();
        statistics.clear();
        var users = factory.fromTransaction(session -> {
            assertEquals(65L, session.createQuery("select count(u) from User u", Long.class).getSingleResult());
            return session.createQuery("select u from User u order by u.id", User.class)
                .setMaxResults(limit)
                .getResultList();
        });
        assertEquals(limit, users.size());
        for (var user : users) {
            var account = AccountResponse.from(user);
            assertEquals(Set.of(Role.TECHNICIAN), account.roles());
            assertEquals(Set.of(Permission.MACHINE_READ), account.explicitGrants());
            assertEquals(Set.of(7L), account.locationIds());
            assertEquals(Set.of(11L), account.machineIds());
        }
        return statistics.getPrepareStatementCount();
    }
}
