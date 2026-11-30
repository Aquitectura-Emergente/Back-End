package com.emsafe.aiforecasting.infrastructure.monolith;

import com.emsafe.aiforecasting.domain.model.ClosedExposureSession;
import com.emsafe.aiforecasting.domain.model.ExposureMethod;
import com.emsafe.aiforecasting.domain.ports.ClosedSessionHistoryPort;
import com.emsafe.aiforecasting.domain.ports.OpenSessionPort;
import com.emsafe.aiforecasting.domain.ports.PositionCatalogPort;
import com.emsafe.aiforecasting.domain.ports.WorkerNamePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Los cuatro puertos de lectura que AI Forecasting tiene hacia otros contextos, ahora sobre HTTP.
 * Antes eran adaptadores en proceso sobre las fachadas públicas de esos contextos
 * ({@code ExposureQueryFacade}, {@code UserRepository}, {@code JobPositionService}); el monolito
 * expone esas mismas fachadas en {@code /internal/**}, así que el contrato no cambia.
 *
 * <p><b>Qué pasa si el monolito no responde</b> (se conserva lo que hacía cada adaptador):</p>
 * <ul>
 *   <li>Nombres de operarios y de puestos: se degradan a vacío con un aviso; la analítica se pinta
 *       con los ids, como hacía {@code PlantPositionCatalogAdapter}.</li>
 *   <li>Jornada abierta e historial: el fallo se propaga, porque una respuesta vacía se leería
 *       como «no hay jornadas» y daría cifras falsas.</li>
 * </ul>
 */
public final class MonolithCatalogAdapters {

    private static final Logger log = LoggerFactory.getLogger(MonolithCatalogAdapters.class);
    private static final ParameterizedTypeReference<Map<Long, String>> NAMES = new ParameterizedTypeReference<>() {
    };

    private MonolithCatalogAdapters() {
    }

    /** Jornada abierta del operario ({@code ExposureQueryFacade#currentExposure}). */
    public static final class OpenSessions implements OpenSessionPort {
        @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
        record OpenSession(String sessionId) {
        }

        private final MonolithClient monolith;

        public OpenSessions(MonolithClient monolith) {
            this.monolith = monolith;
        }

        @Override
        public Optional<String> openSessionId(Long organizationId, Long workerId) {
            if (organizationId == null || workerId == null) return Optional.empty();
            return monolith.find(u -> u.path("/internal/personal-dosimetry/organizations/{org}/workers/{w}/open-session")
                            .build(organizationId, workerId), OpenSession.class)
                    .map(OpenSession::sessionId);
        }
    }

    /**
     * Histórico de jornadas cerradas ({@code ExposureQueryFacade#closedSessions}). Descarta, con aviso,
     * cualquier jornada con otro método o unidad: el contrato congelado es {@code uT*s}.
     */
    public static final class ClosedSessions implements ClosedSessionHistoryPort {
        /** Los campos que publica el monolito; los que no se usan aquí se ignoran. */
        @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
        record ClosedSession(String sessionId, Long workerId, Long jobPositionId, BigDecimal accumulatedIndex,
                             BigDecimal limitIndex, boolean warningRaised, boolean limitExceeded,
                             Instant startedAt, Instant endedAt, boolean coverageComplete, String unit,
                             String methodId) {
        }

        private static final ParameterizedTypeReference<List<ClosedSession>> LIST = new ParameterizedTypeReference<>() {
        };
        private final MonolithClient monolith;

        public ClosedSessions(MonolithClient monolith) {
            this.monolith = monolith;
        }

        @Override
        public List<ClosedExposureSession> closedSessions(Long organizationId, Instant from, Instant to) {
            if (organizationId == null || from == null || to == null || !from.isBefore(to)) return List.of();
            List<ClosedSession> sessions = monolith.get(u -> u
                    .path("/internal/personal-dosimetry/organizations/{org}/closed-sessions")
                    .queryParam("from", from.toString()).queryParam("to", to.toString())
                    .build(organizationId), LIST);
            if (sessions == null) return List.of();
            return sessions.stream().filter(ClosedSessions::supported).map(ClosedSessions::toDomain).toList();
        }

        static boolean supported(ClosedSession s) {
            boolean ok = ExposureMethod.MAGNETIC_TIME_INDEX_V1.equals(s.methodId())
                    && ExposureMethod.MICROTESLA_SECONDS.equals(s.unit())
                    && s.limitIndex() != null && s.limitIndex().signum() > 0
                    && s.accumulatedIndex() != null && s.endedAt() != null;
            if (!ok) {
                log.warn("Skipping closed session {} with unsupported method/unit or missing figures ({} {})",
                        s.sessionId(), s.methodId(), s.unit());
            }
            return ok;
        }

        private static ClosedExposureSession toDomain(ClosedSession s) {
            return new ClosedExposureSession(s.sessionId(), s.workerId(), s.jobPositionId(), s.accumulatedIndex(),
                    s.limitIndex(), s.warningRaised(), s.limitExceeded(), s.startedAt(), s.endedAt(),
                    s.coverageComplete());
        }
    }

    /** Nombres de operarios de la organización (IAM). */
    public static final class WorkerNames implements WorkerNamePort {
        private final MonolithClient monolith;

        public WorkerNames(MonolithClient monolith) {
            this.monolith = monolith;
        }

        @Override
        public Map<Long, String> namesOf(Long organizationId, Set<Long> workerIds) {
            if (organizationId == null || workerIds == null || workerIds.isEmpty()) return new HashMap<>();
            try {
                Map<Long, String> names = monolith.get(u -> u
                        .path("/internal/iam/organizations/{org}/worker-names")
                        .queryParam("ids", workerIds.toArray())
                        .build(organizationId), NAMES);
                return names == null ? new HashMap<>() : new HashMap<>(names);
            } catch (RestClientException e) {
                log.warn("IAM worker names unavailable for organization {}: {}", organizationId, e.toString());
                return new HashMap<>();
            }
        }
    }

    /** Nombres de puesto (Plant Configuration). */
    public static final class PositionNames implements PositionCatalogPort {
        private final MonolithClient monolith;

        public PositionNames(MonolithClient monolith) {
            this.monolith = monolith;
        }

        @Override
        public Map<Long, String> positionNames(Long organizationId) {
            try {
                Map<Long, String> names = monolith.get(u -> u
                        .path("/internal/plant-config/organizations/{org}/position-names")
                        .build(organizationId), NAMES);
                return names == null ? Map.of() : names;
            } catch (RestClientException e) {
                log.warn("Plant Configuration positions unavailable for organization {}: {}", organizationId,
                        e.toString());
                return Map.of();
            }
        }
    }
}
