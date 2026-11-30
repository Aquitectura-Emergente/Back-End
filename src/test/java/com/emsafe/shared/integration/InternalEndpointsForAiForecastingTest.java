package com.emsafe.shared.integration;

import com.emsafe.iam.domain.model.AppUser;
import com.emsafe.iam.domain.model.Role;
import com.emsafe.iam.infrastructure.persistence.UserRepository;
import com.emsafe.iam.infrastructure.security.JwtUtil;
import com.emsafe.personaldosimetry.application.ExposureQueryFacade;
import com.emsafe.plantconfiguration.application.JobPositionService;
import com.emsafe.plantconfiguration.interfaces.rest.dto.JobPositionDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Los endpoints {@code /internal/**} que consulta el microservicio AI Forecasting: lo mismo que sus
 * adaptadores leían en proceso, y solo con token de servicio.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:internal_af;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
class InternalEndpointsForAiForecastingTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwt;
    @Autowired UserRepository users;
    @MockBean ExposureQueryFacade exposures;
    @MockBean JobPositionService positions;

    private final String run = UUID.randomUUID().toString().substring(0, 8);

    private MockHttpServletRequestBuilder asService(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwt.generateServiceToken("ai-forecasting", 60_000));
    }

    private AppUser user(String name, Role role, Long org, String status) {
        return users.save(AppUser.builder().email(name + "-" + run + "@test.local").passwordHash("x").name(name)
                .initials("XX").role(role).status(status).organizationId(org).build());
    }

    @Test
    @DisplayName("la cuenta por correo, sin datos sensibles; desactivada sale enabled=false; inexistente, 404")
    void userByEmail() throws Exception {
        AppUser sso = user("SSO", Role.SSO_RESPONSIBLE, 8L, "active");
        AppUser off = user("Off", Role.SSO_RESPONSIBLE, 8L, "inactive");

        mvc.perform(asService(get("/internal/iam/users/by-email").param("email", sso.getEmail())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(sso.getId()))
                .andExpect(jsonPath("$.role").value("SSO_RESPONSIBLE"))
                .andExpect(jsonPath("$.organizationId").value(8))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist());
        mvc.perform(asService(get("/internal/iam/users/by-email").param("email", off.getEmail())))
                .andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(asService(get("/internal/iam/users/by-email").param("email", "nadie@x.test")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("nombres de operarios: solo los de esa organización y con nombre")
    void workerNames() throws Exception {
        AppUser mine = user("Carlos Rojas", Role.WORKER, 8L, "active");
        AppUser other = user("Ajeno", Role.WORKER, 9L, "active");

        mvc.perform(asService(get("/internal/iam/organizations/8/worker-names")
                        .param("ids", mine.getId() + "," + other.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['" + mine.getId() + "']").value("Carlos Rojas"))
                .andExpect(jsonPath("$['" + other.getId() + "']").doesNotExist());
    }

    @Test
    @DisplayName("jornada abierta e historial, tal como los da la fachada de Personal Dosimetry")
    void dosimetryReads() throws Exception {
        when(exposures.currentExposure(8L, 101L)).thenReturn(Optional.of(new ExposureQueryFacade.CurrentExposure(
                "S-9", BigDecimal.ONE, BigDecimal.TEN, "uT*s", "MAGNETIC_TIME_INDEX_V1", 10L, Instant.now())));
        Instant from = Instant.parse("2026-11-01T05:00:00Z");
        Instant to = Instant.parse("2026-11-29T05:00:00Z");
        Instant end = Instant.parse("2026-11-10T21:00:00Z");
        when(exposures.closedSessions(8L, from, to)).thenReturn(List.of(new ExposureQueryFacade.ClosedSession(
                "S-1", 101L, 10L, new BigDecimal("9700.5"), new BigDecimal("12000"), new BigDecimal("0.8"), true,
                false, end.minusSeconds(8 * 3600), end, end.plusSeconds(60), new BigDecimal("98.50"), false,
                "uT*s", "MAGNETIC_TIME_INDEX_V1")));

        mvc.perform(asService(get("/internal/personal-dosimetry/organizations/8/workers/101/open-session")))
                .andExpect(jsonPath("$.sessionId").value("S-9"));
        mvc.perform(asService(get("/internal/personal-dosimetry/organizations/8/workers/102/open-session")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").doesNotExist());
        mvc.perform(asService(get("/internal/personal-dosimetry/organizations/8/closed-sessions")
                        .param("from", from.toString()).param("to", to.toString())))
                .andExpect(jsonPath("$[0].sessionId").value("S-1"))
                .andExpect(jsonPath("$[0].endedAt").value("2026-11-10T21:00:00Z"))
                .andExpect(jsonPath("$[0].unit").value("uT*s"));
        verify(exposures).closedSessions(eq(8L), eq(from), eq(to));
    }

    @Test
    @DisplayName("nombres de puesto por id")
    void positionNames() throws Exception {
        when(positions.listFor(8L, null)).thenReturn(Arrays.asList(
                new JobPositionDto(10L, 1L, "Zona A", "Prensa", null, null),
                new JobPositionDto(30L, 1L, "Zona A", null, null, null), null));

        mvc.perform(asService(get("/internal/plant-config/organizations/8/position-names")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['10']").value("Prensa"))
                .andExpect(jsonPath("$['30']").doesNotExist());
    }

    @Test
    @DisplayName("sin token de servicio, ninguno responde")
    void allNeedAServiceToken() throws Exception {
        for (String path : List.of("/internal/iam/users/by-email?email=x", "/internal/iam/organizations/8/worker-names?ids=1",
                "/internal/personal-dosimetry/organizations/8/workers/1/open-session",
                "/internal/plant-config/organizations/8/position-names")) {
            mvc.perform(get(path)).andExpect(status().isForbidden());
        }
    }
}
