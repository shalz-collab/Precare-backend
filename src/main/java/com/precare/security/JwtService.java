package com.precare.security;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Service;

import com.precare.auth.User;
import com.precare.config.PreCareProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * Issues and verifies short-lived HS256 access tokens. Access tokens are stateless; long-lived
 * sessions are carried by rotating refresh tokens stored (hashed) in the database.
 */
@Service
public class JwtService {

    private final SecretKey key;
    private final PreCareProperties.Jwt cfg;

    public JwtService(PreCareProperties props) {
        this.cfg = props.jwt();
        byte[] secret = cfg.secret() == null ? new byte[0] : cfg.secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("precare.jwt.secret (PRECARE_JWT_SECRET) must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(secret);
    }

    public record IssuedToken(String token, Instant expiresAt) {
    }

    public IssuedToken issueAccessToken(User user) {
        Instant now = Instant.now();
        Instant exp = now.plus(cfg.accessTokenTtl());
        String token = Jwts.builder()
                .issuer(cfg.issuer())
                .subject(user.getPublicId())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key)
                .compact();
        return new IssuedToken(token, exp);
    }

    /** Returns the user's public id, or throws {@link JwtException} when the token is invalid or expired. */
    public String verifyAndGetSubject(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(cfg.issuer())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return claims.getSubject();
    }

    public long accessTokenTtlSeconds() {
        return cfg.accessTokenTtl().toSeconds();
    }
}
