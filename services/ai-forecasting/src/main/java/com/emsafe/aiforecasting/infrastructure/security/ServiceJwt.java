package com.emsafe.aiforecasting.infrastructure.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Los JWT de EMSafe vistos desde este servicio. Comparte el {@code JWT_SECRET} con IAM (en el
 * monolito), así que:
 * <ul>
 *   <li><b>valida</b> los tokens de usuario que emite IAM sin llamarlo (firma y caducidad), y</li>
 *   <li><b>emite</b> el token de servicio ({@code sub=service:ai-forecasting}, {@code role=SERVICE})
 *       con el que llama a {@code /internal/**} del monolito.</li>
 * </ul>
 */
public class ServiceJwt {

    public static final String SERVICE_ROLE = "SERVICE";
    public static final String SERVICE_SUBJECT_PREFIX = "service:";
    private static final Duration LIFETIME = Duration.ofHours(1);
    private static final Duration RENEW_BEFORE = Duration.ofMinutes(1);

    /** Lo que importa de un token válido. {@code role} es el de IAM ({@code ADMIN}, {@code SSO_RESPONSIBLE}…) o {@code SERVICE}. */
    public record Principal(String subject, String role) {
        public boolean isService() {
            return SERVICE_ROLE.equals(role) && subject != null && subject.startsWith(SERVICE_SUBJECT_PREFIX);
        }
    }

    private final SecretKey key;
    private final String serviceSubject;
    private final Clock clock;
    private String token;
    private Instant expiresAt = Instant.EPOCH;

    public ServiceJwt(String base64Secret, String serviceName, Clock clock) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalStateException("jwt.secret (JWT_SECRET) is required: it must be the monolith's secret");
        }
        this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(base64Secret));
        this.serviceSubject = SERVICE_SUBJECT_PREFIX + serviceName;
        this.clock = clock;
    }

    /** El token es válido (firma y caducidad) → quién es; si no, vacío. */
    public Optional<Principal> verify(String jwt) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).clock(() -> Date.from(clock.instant())).build()
                    .parseSignedClaims(jwt).getPayload();
            return Optional.of(new Principal(claims.getSubject(), claims.get("role", String.class)));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Token de servicio, reutilizado mientras le quede más de un minuto. */
    public synchronized String serviceToken() {
        Instant now = clock.instant();
        if (token == null || now.isAfter(expiresAt.minus(RENEW_BEFORE))) {
            expiresAt = now.plus(LIFETIME);
            token = Jwts.builder()
                    .subject(serviceSubject)
                    .claim("role", SERVICE_ROLE)
                    .issuedAt(Date.from(now))
                    .expiration(Date.from(expiresAt))
                    .signWith(key)
                    .compact();
        }
        return token;
    }
}
