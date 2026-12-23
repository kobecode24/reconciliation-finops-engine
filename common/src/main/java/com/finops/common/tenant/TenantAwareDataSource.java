package com.finops.common.tenant;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Tells PostgreSQL which tenant a connection works for, so that the row-level security
 * policies ({@code tenant_id = current_setting('app.tenant')}) apply to every query,
 * including plain JDBC.
 *
 * <p>The value is written on <em>every</em> checkout, also when there is no tenant (empty
 * string, which matches no row). A pooled connection can therefore never carry over the tenant
 * of its previous user. This relies on one client per server connection: behind PgBouncer in
 * transaction mode it would have to be set per transaction instead.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return withTenant(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return withTenant(super.getConnection(username, password));
    }

    private static Connection withTenant(Connection connection) throws SQLException {
        String tenant = TenantContext.get();
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT set_config('app.tenant', ?, false)")) {
            statement.setString(1, tenant == null ? "" : tenant);
            statement.execute();
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }
}
