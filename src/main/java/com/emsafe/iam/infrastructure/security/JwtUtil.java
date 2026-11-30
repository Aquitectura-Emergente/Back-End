package com.emsafe.iam.infrastructure.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;

@Slf4j
@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private long expirationMs;

    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
    }

    public String generateToken(String email, String role, Long userId) {
        return Jwts.builder()
                .subject(email)
                .claim("role", role)
                .claim("userId", userId)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expirationMs))
                .signWith(getKey())
                .compact();
    }

    /** Rol de los tokens servicio↔servicio. No existe en {@code Role}: ningún usuario puede tenerlo. */
    public static final String SERVICE_ROLE = "SERVICE";
    /** Prefijo del sujeto de un token de servicio ({@code service:ingestion}, {@code service:emsafe-backend}). */
    public static final String SERVICE_SUBJECT_PREFIX = "service:";

    /**
     * Token con el que el monolito se identifica ante otro servicio (AI Forecasting). Los
     * microservicios firman los suyos con el mismo secreto.
     */
    public String generateServiceToken(String serviceName, long lifetimeMs) {
        return Jwts.builder()
                .subject(SERVICE_SUBJECT_PREFIX + serviceName)
                .claim("role", SERVICE_ROLE)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + lifetimeMs))
                .signWith(getKey())
                .compact();
    }

    /** {@code true} si el token (ya validado) es de un servicio y no de un usuario. */
    public boolean isServiceToken(String token) {
        Claims claims = parseClaims(token);
        String subject = claims.getSubject();
        return SERVICE_ROLE.equals(claims.get("role", String.class))
                && subject != null && subject.startsWith(SERVICE_SUBJECT_PREFIX);
    }

    public long getExpirationMs() {
        return expirationMs;
    }

    public String extractEmail(String token) {
        return parseClaims(token).getSubject();
    }

    public String extractRole(String token) {
        return parseClaims(token).get("role", String.class);
    }

    public Long extractUserId(String token) {
        return parseClaims(token).get("userId", Long.class);
    }

    public boolean isTokenValid(String token) {
        try {
            Claims claims = parseClaims(token);
            return !claims.getExpiration().before(new Date());
        } catch (Exception ex) {
            log.warn("JWT validation failed: {}", ex.getMessage());
            return false;
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
