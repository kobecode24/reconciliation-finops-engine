package com.finops.common.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Token checks shared by the servlet services. */
public final class FinopsJwt {

    private FinopsJwt() {
    }

    /**
     * Accepts RS256 only and checks expiry and issuer. The issuer is compared with the token's
     * {@code iss}, the URL the browser uses; the keys may be fetched from an internal URL.
     */
    public static JwtDecoder decoder(String jwkSetUri, String issuerUri) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuerUri));
        VerifiedTokens verified = new VerifiedTokens();
        return token -> verified.find(token).orElseGet(() -> verified.add(decoder.decode(token)));
    }

    /** Keycloak realm role {@code finops-checker} becomes {@code ROLE_CHECKER}. */
    public static Collection<GrantedAuthority> authorities(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream()
                .map(String::valueOf)
                .filter(role -> role.startsWith("finops-"))
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority(
                        "ROLE_" + role.substring("finops-".length()).toUpperCase()))
                .toList();
    }

    public static Converter<Jwt, AbstractAuthenticationToken> authenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(FinopsJwt::authorities);
        return converter::convert;
    }
}
