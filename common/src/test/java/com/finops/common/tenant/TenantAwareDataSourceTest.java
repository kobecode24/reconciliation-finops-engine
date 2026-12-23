package com.finops.common.tenant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantAwareDataSourceTest {

    private final DataSource pool = mock();
    private final PreparedStatement statement = mock();
    private final Connection living = mock();
    private final Connection dead = mock();

    @BeforeEach
    void connections() throws SQLException {
        when(living.prepareStatement(anyString())).thenReturn(statement);
        when(dead.prepareStatement(anyString())).thenThrow(new SQLException("An I/O error occurred", "08006"));
    }

    @Test
    @DisplayName("everybody who gets a connection gets it for the own tenant, or for none")
    void tenantIsSet() throws Exception {
        when(pool.getConnection()).thenReturn(living);
        DataSource source = new TenantAwareDataSource(pool);
        assertThat(TenantContext.<Connection>call("acme", source::getConnection)).isSameAs(living);
        verify(statement).setString(1, "acme");
        source.getConnection();
        verify(statement).setString(1, "");
    }

    @Test
    @DisplayName("a dead connection goes back to the pool, and the next one is used")
    void deadConnection() throws SQLException {
        when(pool.getConnection()).thenReturn(dead, dead, living);
        assertThat(new TenantAwareDataSource(pool).getConnection()).isSameAs(living);
        verify(dead, times(2)).close();
        verify(living, never()).close();
    }

    @Test
    @DisplayName("if the database is really gone, the error comes through")
    void deadDatabase() throws SQLException {
        when(pool.getConnection()).thenReturn(dead);
        assertThatThrownBy(() -> new TenantAwareDataSource(pool).getConnection()).isInstanceOf(SQLException.class);
        verify(dead, times(3)).close();
    }
}
