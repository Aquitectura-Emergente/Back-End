package com.emsafe.devicemanagement.interfaces.internal;

import com.emsafe.devicemanagement.interfaces.mqtt.MqttMessageRouter;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * Entrada de los mensajes MQTT que reenvía el microservicio de ingesta
 * ({@code services/ingestion}). Solo con token de servicio ({@code /internal/**}).
 *
 * <p>Es la misma costura que usaba el suscriptor en proceso: {@link MqttMessageRouter#route}. Por
 * eso un mensaje se trata igual llegue por aquí o por el perfil {@code ingestion}: validación del
 * contrato, reglas de negocio ({@code unknown organization}, {@code does not belong}…),
 * deduplicación por {@code ReadingIdentity} y difusión por STOMP.</p>
 *
 * <p>Responde <b>202</b> también cuando el mensaje se descarta por no cumplir el contrato o una
 * regla: el router ya lo registra en el log y reenviarlo no cambiaría nada. Solo un fallo
 * inesperado (p. ej. la base de datos caída) sale como 5xx, y entonces la ingesta reintenta.</p>
 */
@Hidden
@RestController
@RequestMapping("/internal/device-management")
@RequiredArgsConstructor
public class MqttForwardedMessageController {

    private final MqttMessageRouter router;

    public record ForwardedMessage(@NotBlank String topic, @NotNull String payload) {
    }

    @PostMapping("/mqtt-messages")
    public ResponseEntity<Void> receive(@Valid @RequestBody ForwardedMessage message) {
        router.route(message.topic(), message.payload().getBytes(StandardCharsets.UTF_8));
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }
}
