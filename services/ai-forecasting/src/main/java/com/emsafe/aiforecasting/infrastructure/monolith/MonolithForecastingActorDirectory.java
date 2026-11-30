package com.emsafe.aiforecasting.infrastructure.monolith;

import com.emsafe.aiforecasting.application.ForecastingActor;
import com.emsafe.aiforecasting.application.ForecastingActorDirectory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Directorio de actores sobre IAM, que vive en el monolito ({@code GET /internal/iam/users/by-email}).
 * Era {@code IamForecastingActorDirectory}, que leía {@code UserRepository} en proceso; la regla de a
 * qué organización representa cada cuenta no cambia:
 * <ul>
 *   <li>ADMIN: administrador, sin organización (ve todas).</li>
 *   <li>CLIENT con clientType=company: la organización es el id del propio usuario.</li>
 *   <li>SSO_RESPONSIBLE: la organización es {@code users.organization_id}; si es null, ninguna.</li>
 *   <li>Cualquier otro rol (WORKER, TECHNICIAN, CLIENT individual): ninguna organización → 403.</li>
 * </ul>
 * Una cuenta desactivada se trata como desconocida, igual que hacía {@code JwtAuthFilter} del
 * monolito con un token aún vigente.
 *
 * <p>Guarda cada respuesta {@value #TTL_SECONDS} s: una pantalla del portal hace varias peticiones
 * seguidas y no hace falta preguntar al monolito en cada una. Desactivar una cuenta tarda como
 * mucho eso en notarse aquí.</p>
 */
public class MonolithForecastingActorDirectory implements ForecastingActorDirectory {

    static final long TTL_SECONDS = 30;
    private static final String COMPANY = "company";

    /** Lo que devuelve el monolito. */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record UserSummary(Long id, String role, String clientType, Long organizationId, boolean enabled) {
    }

    private record Cached(Optional<ForecastingActor> actor, Instant until) {
    }

    private final MonolithClient monolith;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public MonolithForecastingActorDirectory(MonolithClient monolith, Clock clock) {
        this.monolith = monolith;
        this.clock = clock;
    }

    @Override
    public Optional<ForecastingActor> findByUsername(String username) {
        Instant now = clock.instant();
        Cached hit = cache.get(username);
        if (hit != null && now.isBefore(hit.until())) return hit.actor();
        Optional<ForecastingActor> actor = monolith.find(
                        u -> u.path("/internal/iam/users/by-email").queryParam("email", username).build(),
                        UserSummary.class)
                .filter(UserSummary::enabled)
                .map(MonolithForecastingActorDirectory::toActor);
        cache.put(username, new Cached(actor, now.plus(Duration.ofSeconds(TTL_SECONDS))));
        return actor;
    }

    static ForecastingActor toActor(UserSummary user) {
        boolean admin = "ADMIN".equals(user.role());
        return new ForecastingActor(user.id(), admin, organizationOf(user));
    }

    private static Long organizationOf(UserSummary user) {
        if ("CLIENT".equals(user.role()) && COMPANY.equalsIgnoreCase(user.clientType())) {
            return user.id();
        }
        if ("SSO_RESPONSIBLE".equals(user.role())) {
            return user.organizationId();
        }
        return null;
    }
}
