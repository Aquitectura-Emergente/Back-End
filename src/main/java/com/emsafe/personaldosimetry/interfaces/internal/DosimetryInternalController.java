package com.emsafe.personaldosimetry.interfaces.internal;

import com.emsafe.personaldosimetry.application.ExposureQueryFacade;
import com.emsafe.personaldosimetry.application.ExposureQueryFacade.ClosedSession;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * La fachada pública de lectura de Personal Dosimetry ({@link ExposureQueryFacade}) expuesta a
 * otros servicios. Solo con token de servicio ({@code /internal/**}). Es la misma fachada que AI
 * Forecasting usaba en proceso: el contrato no cambia, solo el transporte.
 */
@Hidden
@RestController
@RequestMapping("/internal/personal-dosimetry/organizations/{organizationId}")
@RequiredArgsConstructor
public class DosimetryInternalController {

    private final ExposureQueryFacade exposures;

    /** {@code sessionId} ausente si el operario no tiene jornada abierta. */
    public record OpenSession(String sessionId) {
    }

    @GetMapping("/workers/{workerId}/open-session")
    public OpenSession openSession(@PathVariable Long organizationId, @PathVariable Long workerId) {
        return new OpenSession(exposures.currentExposure(organizationId, workerId)
                .map(ExposureQueryFacade.CurrentExposure::sessionId).orElse(null));
    }

    /** Jornadas {@code CLOSED} cuyo fin cae en {@code [from, to)}; ver {@link ExposureQueryFacade#closedSessions}. */
    @GetMapping("/closed-sessions")
    public List<ClosedSession> closedSessions(@PathVariable Long organizationId,
                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return exposures.closedSessions(organizationId, from, to);
    }
}
