package com.generalform.security;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class JwtServiceTest {

    private static final String SECRET = Base64.getEncoder().encodeToString(
            "enterprise-grade-excel-builder-jwt-secret-key-256-bits!!".getBytes());

    private final JwtService jwtService = new JwtService(SECRET, 30, 7);

    private AppUser user() {
        return AppUser.builder()
                .username("analyst1")
                .email("analyst1@i2vworld.com")
                .role(Role.ANALYST)
                .enabled(true)
                .build();
    }

    @Test
    @DisplayName("access token roundtrip exposes username and role")
    void accessToken() {
        String token = jwtService.generateAccessToken(user());
        Claims claims = jwtService.parse(token);
        assertThat(claims.getSubject()).isEqualTo("analyst1");
        assertThat(claims.get("type")).isEqualTo("access");
        assertThat(claims.get("role")).isEqualTo("ANALYST");
        assertThat(jwtService.isValid(token, "access")).isTrue();
    }

    @Test
    @DisplayName("refresh token is not accepted as an access token (type claim)")
    void refreshNotReplayableAsAccess() {
        String refresh = jwtService.generateRefreshToken(user());
        assertThat(jwtService.isValid(refresh, "access")).isFalse();
        assertThat(jwtService.isValid(refresh, "refresh")).isTrue();
    }

    @Test
    @DisplayName("expired tokens are rejected")
    void expired() {
        JwtService shortLived = new JwtService(SECRET, -1, 7);
        String token = shortLived.generateAccessToken(user());
        assertThat(jwtService.isValid(token, "access")).isFalse();
    }

    @Test
    @DisplayName("tampered tokens are rejected")
    void tampered() {
        String token = jwtService.generateAccessToken(user());
        String tampered = token.substring(0, token.length() - 4) + "AAAA";
        assertThat(jwtService.isValid(tampered, "access")).isFalse();
    }
}
