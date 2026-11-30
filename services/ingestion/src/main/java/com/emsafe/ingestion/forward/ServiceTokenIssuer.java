package com.emsafe.ingestion.forward;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Emite el token con el que este servicio se identifica ante el monolito.
 *
 * <p>Es un JWT HS256 firmado con el mismo {@code JWT_SECRET} que usa IAM, con sujeto
 * {@code service:<nombre>} y {@code role=SERVICE}. El monolito lo reconoce en
 * {@code JwtAuthFilter} y solo le abre {@code /internal/**}. Ningún usuario puede tener ese rol:
 * {@code Role} no lo contiene.</p>
 *
 * <p>Se reutiliza mientras le quede más de un minuto de vida, para no firmar uno por mensaje.</p>
 */
public class ServiceTokenIssuer {

    static final Duration LIFETIME = Duration.ofHours(1);
    private static final Duration RENEW_BEFORE = Duration.ofMinutes(1);

    private final SecretKey key;
    private final String subject;
    private final Clock clock;
    private String token;
    private Instant expiresAt = Instant.EPOCH;

    public ServiceTokenIssuer(String base64Secret, String serviceName, Clock clock) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalStateException("emsafe.ingestion.jwt-secret (JWT_SECRET) is required");
        }
        this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(base64Secret));
        this.subject = "service:" + serviceName;
        this.clock = clock;
    }

    public synchronized String token() {
        Instant now = clock.instant();
        if (token == null || now.isAfter(expiresAt.minus(RENEW_BEFORE))) {
            expiresAt = now.plus(LIFETIME);
            token = Jwts.builder()
                    .subject(subject)
                    .claim("role", "SERVICE")
                    .issuedAt(Date.from(now))
                    .expiration(Date.from(expiresAt))
                    .signWith(key)
                    .compact();
        }
        return token;
    }
}
