package com.scentstation.identity.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class PendingApprovalSchemaMigrationTest {
    private static final String MODE = "hibernate.hbm2ddl.auto";
    private static final String ALTER = "ALTER TABLE users ADD COLUMN pending_approval BIT(1) NOT NULL DEFAULT 0";
    private final DataSource source = mock(DataSource.class);
    private final PendingApprovalSchemaMigration migration = new PendingApprovalSchemaMigration(source);

    @Test
    void leavesExplicitValidateModeReadOnly() {
        var properties = new HashMap<String, Object>(Map.of(MODE, "validate"));
        migration.customize(properties);
        verifyNoInteractions(source);
    }

    @Test
    void leavesAnEmptySchemaToExistingBootstrap() throws SQLException {
        var statement = answers(0, 0, 0, 0);
        var properties = updateMode();
        migration.customize(properties);
        assertEquals("update", properties.get(MODE));
        verify(statement, never()).execute(anyString());
    }

    @Test
    void existingColumnIsPreservedAndOtherDdlIsDisabled() throws SQLException {
        var statement = answers(1, 1, 1, 0);
        var properties = updateMode();
        migration.customize(properties);
        assertEquals("validate", properties.get(MODE));
        verify(statement, never()).execute(anyString());
    }

    @Test
    void upgradesLegacySchemaWithOnlyTheAdditiveColumn() throws SQLException {
        var statement = answers(1, 1, 0, 0);
        var properties = updateMode();
        migration.customize(properties);
        verify(statement).execute(ALTER);
        assertEquals("validate", properties.get(MODE));
    }

    @Test
    void rejectsUnresolvedLegacyRequestsBeforeAlter() throws SQLException {
        var statement = answers(1, 1, 0, 1);
        assertThrows(IllegalStateException.class, () -> migration.customize(updateMode()));
        verify(statement, never()).execute(anyString());
    }

    private Statement answers(int users, int tables, int column, int requests) throws SQLException {
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0);
            int value;
            if (sql.contains("FROM information_schema.columns")) value = column;
            else if (sql.contains("table_name = 'users'")) value = users;
            else if (sql.contains("FROM information_schema.tables")) value = tables;
            else if (sql.contains("SELECT EXISTS")) value = requests;
            else if (sql.contains("@@SESSION")) value = 60;
            else value = 1;
            var result = mock(ResultSet.class);
            when(result.next()).thenReturn(true);
            when(result.getInt(1)).thenReturn(value);
            return result;
        });
        return statement;
    }

    private HashMap<String, Object> updateMode() {
        return new HashMap<>(Map.of(MODE, "update"));
    }
}
