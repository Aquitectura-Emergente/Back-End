package com.emsafe.devicemanagement.interfaces.internal;

import com.emsafe.devicemanagement.interfaces.mqtt.MqttMessageRouter;
import com.emsafe.iam.domain.model.AppUser;
import com.emsafe.iam.domain.model.Role;
import com.emsafe.iam.infrastructure.persistence.UserRepository;
import com.emsafe.iam.infrastructure.security.JwtUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La puerta por la que entra el microservicio de ingesta: solo con token de servicio, y el token de
 * servicio no abre nada más.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:dminternal;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
class MqttForwardedMessageControllerTest {

    static final String BODY = "{\"topic\":\"edge/EDGE-PLANTA-01/status\",\"payload\":\"{\\\"status\\\":\\\"ONLINE\\\"}\"}";

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwt;
    @Autowired UserRepository users;
    @MockBean MqttMessageRouter router;

    @Test
    @DisplayName("con token de servicio el mensaje llega al router tal cual y responde 202")
    void serviceTokenReachesTheRouter() throws Exception {
        mvc.perform(post("/internal/device-management/mqtt-messages")
                        .header("Authorization", "Bearer " + jwt.generateServiceToken("ingestion", 60_000))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isAccepted());
        verify(router).route(eq("edge/EDGE-PLANTA-01/status"),
                eq("{\"status\":\"ONLINE\"}".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("ni sin token ni con el de un ADMIN se puede entrar a /internal")
    void usersCannotUseTheInternalEndpoint() throws Exception {
        String email = "admin-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        AppUser admin = users.save(AppUser.builder().email(email).passwordHash("x").name("Admin").initials("AD")
                .role(Role.ADMIN).status("active").build());

        mvc.perform(post("/internal/device-management/mqtt-messages")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post("/internal/device-management/mqtt-messages")
                        .header("Authorization", "Bearer " + jwt.generateToken(email, "ADMIN", admin.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        verify(router, never()).route(any(), any());
    }

    @Test
    @DisplayName("un token de servicio no abre la API de usuarios")
    void serviceTokenDoesNotOpenTheUserApi() throws Exception {
        mvc.perform(get("/api/users")
                        .header("Authorization", "Bearer " + jwt.generateServiceToken("ingestion", 60_000)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("un cuerpo sin tópico es un 400 y no llega al router")
    void missingTopicIsBadRequest() throws Exception {
        mvc.perform(post("/internal/device-management/mqtt-messages")
                        .header("Authorization", "Bearer " + jwt.generateServiceToken("ingestion", 60_000))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"payload\":\"{}\"}"))
                .andExpect(status().isBadRequest());
        verify(router, never()).route(any(), any());
    }
}
