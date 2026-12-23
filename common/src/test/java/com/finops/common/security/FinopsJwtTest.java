package com.finops.common.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tokens that somebody might try, checked with the decoder of the services and a real key server. */
class FinopsJwtTest {

    private static final String ISSUER = "https://keycloak.example/realms/finops";

    private static HttpServer keyServer;
    private static RSAKey key;
    private static JwtDecoder decoder;

    @BeforeAll
    static void serveKeys() throws IOException, JOSEException {
        key = new RSAKeyGenerator(2048).keyID("k1").generate();
        byte[] keys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        keyServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        keyServer.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, keys.length);
            try (var body = exchange.getResponseBody()) {
                body.write(keys);
            }
        });
        keyServer.start();
        decoder = FinopsJwt.decoder("http://localhost:" + keyServer.getAddress().getPort() + "/certs", ISSUER);
    }

    @AfterAll
    static void stop() {
        keyServer.stop(0);
    }

    @Test
    void validToken() throws JOSEException {
        Jwt jwt = decoder.decode(sign(claims(300).build(), key));
        assertThat(FinopsJwt.authenticationConverter().convert(jwt).getAuthorities()).extracting(Object::toString)
                .contains("ROLE_CHECKER").doesNotContain("ROLE_OFFLINE_ACCESS");
    }

    @Test
    @DisplayName("a token that was accepted before is refused once it has expired")
    void rememberedTokenExpires() throws Exception {
        VerifiedTokens verified = new VerifiedTokens();
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("u1");
        verified.add(jwt.expiresAt(Instant.now().plusMillis(300)).build());
        assertThat(verified.find("t")).isPresent();
        assertThat(verified.find("other")).isEmpty();
        Thread.sleep(400);
        assertThat(verified.find("t")).isEmpty();
    }

    @Test
    @DisplayName("a changed token does not profit from the verified one")
    void changedToken() throws JOSEException {
        String token = sign(claims(300).build(), key);
        decoder.decode(token);
        assertThatThrownBy(() -> decoder.decode(token.substring(0, token.length() - 4) + "AAAA")).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredToken() {
        assertThatThrownBy(() -> decoder.decode(sign(claims(-120).build(), key))).isInstanceOf(JwtException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void tokenOfAnotherRealm() {
        assertThatThrownBy(() -> decoder.decode(sign(claims(300).issuer("https://keycloak.example/realms/other").build(), key)))
                .isInstanceOf(JwtException.class).hasMessageContaining("iss");
    }

    @Test
    void signedWithAnotherKey() throws JOSEException {
        RSAKey other = new RSAKeyGenerator(2048).keyID("k1").generate();
        assertThatThrownBy(() -> decoder.decode(sign(claims(300).build(), other))).isInstanceOf(JwtException.class);
    }

    @Test
    void notSigned() {
        assertThatThrownBy(() -> decoder.decode(new PlainJWT(claims(300).build()).serialize())).isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("the public key, used as a password for another algorithm")
    void confusedAlgorithm() throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("k1").build(), claims(300).build());
        jwt.sign(new MACSigner(key.toPublicJWK().toRSAPublicKey().getEncoded()));
        assertThatThrownBy(() -> decoder.decode(jwt.serialize())).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenWithoutRoles() {
        Jwt jwt = Jwt.withTokenValue("x").header("alg", "RS256").claim("sub", "u1").build();
        assertThat(FinopsJwt.authorities(jwt)).isEmpty();
    }

    private static JWTClaimsSet.Builder claims(int secondsValid) {
        return new JWTClaimsSet.Builder().subject("u1").issuer(ISSUER)
                .expirationTime(Date.from(Instant.now().plusSeconds(secondsValid)))
                .claim("realm_access", Map.of("roles", List.of("finops-checker", "offline_access")));
    }

    private static String sign(JWTClaimsSet claims, RSAKey key) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }
}
