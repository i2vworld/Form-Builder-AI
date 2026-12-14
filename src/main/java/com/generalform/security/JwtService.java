package com.generalform.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

/**
 * JWT issuance and validation (HS256). Access tokens are short-lived; refresh
 * tokens carry a "type" claim so they cannot be replayed as access tokens.
 */
@Service
@Slf4j
public class JwtService {

    private final SecretKey key;
    private final long accessTokenTtlMs;
    private final long refreshTokenTtlMs;

    @Autowired
    public JwtService(@Value("${app.security.jwt.secret:}") String secret,
                      @Value("${app.security.jwt.access-token-ttl-minutes:30}") long accessTtlMinutes,
                      @Value("${app.security.jwt.refresh-token-ttl-days:7}") long refreshTtlDays,
                      @Value("${app.security.require-auth:false}") boolean requireAuth) {
        String configuredSecret = secret == null ? "" : secret.trim();
        if (configuredSecret.isBlank() && !requireAuth) {
            this.key = Keys.secretKeyFor(SignatureAlgorithm.HS256);
            log.warn("JWT_SECRET is not configured while REQUIRE_AUTH=false; using an ephemeral local-development key");
        } else {
            byte[] keyBytes;
            try {
                keyBytes = Base64.getDecoder().decode(configuredSecret);
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("JWT_SECRET must be valid Base64 and decode to at least 32 bytes (256-bit HS256 key)", ex);
            }
            if (keyBytes.length < 32) {
                throw new IllegalStateException("JWT_SECRET must decode to at least 32 bytes (256-bit HS256 key)");
            }
            this.key = Keys.hmacShaKeyFor(keyBytes);
        }
        this.accessTokenTtlMs = accessTtlMinutes * 60_000L;
        this.refreshTokenTtlMs = refreshTtlDays * 86_400_000L;
    }

    /** Preserves the simple constructor used by unit tests and callers outside Spring. */
    public JwtService(String secret, long accessTtlMinutes, long refreshTtlDays) {
        this(secret, accessTtlMinutes, refreshTtlDays, true);
    }

    public String generateAccessToken(AppUser user) {
        return buildToken(user, "access", accessTokenTtlMs);
    }

    public String generateRefreshToken(AppUser user) {
        return buildToken(user, "refresh", refreshTokenTtlMs);
    }

    private String buildToken(AppUser user, String type, long ttlMs) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(user.getUsername())
                .claim("type", type)
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(ttlMs)))
                .signWith(key)
                .compact();
    }

    public Claims parse(String token) throws JwtException {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean isValid(String token, String expectedType) {
        try {
            Claims claims = parse(token);
            return expectedType.equals(claims.get("type", String.class))
                    && claims.getExpiration().after(new Date());
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    public String extractUsername(String token) {
        return parse(token).getSubject();
    }
}
