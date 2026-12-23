package com.finops.common.tenant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Runs the request for the tenant in the caller's token. A logged-in caller without a tenant
 * gets 403. Register it in the security filter chain, after authorization.
 */
public class TenantFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            chain.doFilter(request, response); // public endpoint
            return;
        }

        Optional<String> tenant = TenantClaim.from(jwt.getToken().getClaims());
        if (tenant.isEmpty()) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "The token does not name one organization");
            return;
        }

        IOException[] io = new IOException[1];
        ServletException[] servlet = new ServletException[1];
        TenantContext.run(tenant.get(), () -> {
            try {
                chain.doFilter(request, response);
            } catch (IOException e) {
                io[0] = e;
            } catch (ServletException e) {
                servlet[0] = e;
            }
        });
        if (io[0] != null) throw io[0];
        if (servlet[0] != null) throw servlet[0];
    }
}
