package com.finops.worker.system;

import com.finops.common.security.FinopsJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The operator belongs to no organization, and everywhere else such a token is refused. Here it is the other way
 * round: an admin of an organization must not see totals, because they say something about the other
 * organizations. No tenant is set, so row-level security shows no row to anything that is called from here.
 */
@Configuration
class PlatformSecurity {

    @Bean
    @Order(1)
    SecurityFilterChain platformSecurityFilterChain(HttpSecurity http) {
        return http.securityMatcher("/api/v1/platform/**")
                .csrf(AbstractHttpConfigurer::disable) // no cookies, every request carries a token
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(FinopsJwt.authenticationConverter())))
                .authorizeHttpRequests(requests -> requests.anyRequest().hasRole("OPERATOR"))
                .build();
    }
}
