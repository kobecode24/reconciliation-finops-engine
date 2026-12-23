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

    private static final int ATTEMPTS = 3;
    private static final String CONNECTION_LOST = "08006";

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        for (int attempt = 1; ; attempt++) {
            Connection connection = super.getConnection();
            try {
                return withTenant(connection);
            } catch (SQLException e) {
                // The pool does not check a connection that was in use a moment ago. If it died since, the next one may live
                if (attempt == ATTEMPTS || !CONNECTION_LOST.equals(e.getSQLState())) {
                    throw e;
                }
            }
        }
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
