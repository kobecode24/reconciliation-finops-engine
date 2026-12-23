package com.finops.common.tenant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantIsolationTest {

    private final TenantFilter filter = new TenantFilter();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void requestRunsForTheTenantOfTheToken() throws Exception {
        login(List.of("acme"));
        String[] seen = new String[1];
        filter.doFilter(new MockHttpServletRequest(), response, (request, answer) -> seen[0] = TenantContext.require());
        assertThat(seen[0]).isEqualTo("acme");
        assertThat(TenantContext.get()).as("afterwards").isNull();
    }

    @Test
    void tokenWithoutOrWithTwoOrganizationsIsRefused() throws Exception {
        for (List<String> organizations : List.of(List.<String>of(), List.of("acme", "globex"))) {
            login(organizations);
            FilterChain chain = mock();
            MockHttpServletResponse refused = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest(), refused, chain);
            assertThat(refused.getStatus()).isEqualTo(403);
            org.mockito.Mockito.verifyNoInteractions(chain);
        }
    }

    @Test
    void publicRequestHasNoTenant() throws Exception {
        String[] seen = {"unset"};
        filter.doFilter(new MockHttpServletRequest(), response, (request, answer) -> seen[0] = TenantContext.get());
        assertThat(seen[0]).isNull();
    }

    @Test
    void errorsAreNotSwallowed() {
        login(List.of("acme"));
        assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest(), response, (request, answer) -> { throw new IOException("a"); }))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest(), response, (request, answer) -> { throw new ServletException("b"); }))
                .isInstanceOf(ServletException.class);
    }

    @Test
    void workInsideOfOtherWorkGivesTheTenantBack() {
        TenantContext.run("acme", () -> {
            TenantContext.run("globex", () -> assertThat(TenantContext.require()).isEqualTo("globex"));
            assertThat(TenantContext.require()).isEqualTo("acme");
        });
        assertThatThrownBy(TenantContext::require).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TenantContext.run("a'; DROP", () -> { })).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("every connection is told its tenant, also if there is none, and closed if that fails")
    void connections() throws SQLException {
        DataSource target = mock();
        Connection connection = mock();
        PreparedStatement statement = mock();
        when(target.getConnection()).thenReturn(connection);
        when(target.getConnection("u", "p")).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        DataSource dataSource = new TenantAwareDataSource(target);

        TenantContext.call("acme", dataSource::getConnection);
        verify(statement).setString(1, "acme");
        dataSource.getConnection("u", "p");
        verify(statement).setString(1, "");

        when(statement.execute()).thenThrow(new SQLException("gone"));
        assertThatThrownBy(dataSource::getConnection).isInstanceOf(SQLException.class);
        verify(connection).close();
    }

    private static void login(List<String> organizations) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("x").header("alg", "RS256").subject("u1").claim("organization", organizations).build(), List.of()));
    }
}
