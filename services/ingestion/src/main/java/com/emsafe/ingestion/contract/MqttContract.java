package com.emsafe.ingestion.contract;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Validación de los mensajes <b>entrantes</b> del contrato MQTT (esquema 1.x).
 *
 * <p>Es la misma comprobación de forma que hace
 * {@code com.emsafe.devicemanagement.infrastructure.mqtt.contract.MqttContract} en el monolito,
 * copiada a propósito: cada servicio es dueño de su parser y no comparten librería. Un mensaje
 * malformado se descarta <b>aquí</b>, en el borde, sin gastar una petición al monolito.</p>
 *
 * <p>Lo que <b>no</b> se valida aquí son los enums de dominio ({@code deviceType},
 * {@code quality}…) ni la pertenencia a una organización: eso lo decide el monolito, que tiene
 * los datos. Si el contrato añade un valor, solo cambia el monolito.</p>
 */
public final class MqttContract {

    private static final Pattern SUPPORTED_SCHEMA = Pattern.compile("1\\.\\d+");
    private static final ObjectMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private MqttContract() {
    }

    public enum TopicKind { TELEMETRY, DEVICE_STATUS, PLUG_STATE, EDGE_STATUS, UNKNOWN }

    public record Topic(TopicKind kind, String id) {
    }

    // ── Mensajes (los nombres de campo son los del contrato) ──────────────────

    public record TelemetryMessage(String schemaVersion, String messageId, String organizationId, String edgeNodeId,
                                   String deviceId, String deviceType, String publishedAt,
                                   List<TelemetryReading> readings) {
    }

    public record TelemetryReading(Long sequence, String capturedAt, String capturedAtSource, String receivedAt,
                                   Double magneticFluxDensityUT, String origin, String quality) {
    }

    public record DeviceStatusMessage(String schemaVersion, String deviceId, String edgeNodeId, String connectivity,
                                      String changedAt, String firmwareVersion, Integer batteryLevel) {
    }

    public record EdgeStatusMessage(String status, String changedAt) {
    }

    public record PlugStateMessage(String schemaVersion, String plugId, String state, String commandId,
                                   String source, String changedAt) {
    }

    public static Topic parseTopic(String topic) {
        String[] parts = topic == null ? new String[0] : topic.split("/");
        if (parts.length == 3 && !parts[1].isBlank()) {
            if ("iot".equals(parts[0])) {
                return switch (parts[2]) {
                    case "telemetry" -> new Topic(TopicKind.TELEMETRY, parts[1]);
                    case "status" -> new Topic(TopicKind.DEVICE_STATUS, parts[1]);
                    case "state" -> new Topic(TopicKind.PLUG_STATE, parts[1]);
                    default -> new Topic(TopicKind.UNKNOWN, parts[1]);
                };
            }
            if ("edge".equals(parts[0]) && "status".equals(parts[2])) {
                return new Topic(TopicKind.EDGE_STATUS, parts[1]);
            }
        }
        return new Topic(TopicKind.UNKNOWN, null);
    }

    /**
     * Comprueba que el mensaje cumple el contrato para su tópico.
     *
     * @return el tipo de tópico (UNKNOWN si el tópico no es del contrato y se debe ignorar)
     * @throws ContractViolation si el mensaje no cumple el contrato
     */
    public static TopicKind validate(String topicName, byte[] payload) {
        Topic topic = parseTopic(topicName);
        switch (topic.kind()) {
            case TELEMETRY -> {
                TelemetryMessage m = parseTelemetry(payload);
                sameId(topic, m.deviceId(), "deviceId");
            }
            case DEVICE_STATUS -> sameId(topic, parseDeviceStatus(payload).deviceId(), "deviceId");
            case EDGE_STATUS -> parseEdgeStatus(payload);
            case PLUG_STATE -> sameId(topic, parsePlugState(payload).plugId(), "plugId");
            case UNKNOWN -> {
                // Tópico ajeno al contrato: no es un error, simplemente no es para la ingesta.
            }
        }
        return topic.kind();
    }

    public static TelemetryMessage parseTelemetry(byte[] payload) {
        TelemetryMessage m = read(payload, TelemetryMessage.class);
        requireSchema(m.schemaVersion());
        require(m.messageId(), "messageId");
        require(m.organizationId(), "organizationId");
        require(m.edgeNodeId(), "edgeNodeId");
        require(m.deviceId(), "deviceId");
        require(m.deviceType(), "deviceType");
        if ("SMART_PLUG".equals(m.deviceType())) throw new ContractViolation("deviceType SMART_PLUG has no telemetry");
        if (m.readings() == null || m.readings().isEmpty()) throw new ContractViolation("readings is empty");
        for (TelemetryReading r : m.readings()) {
            if (r == null || r.sequence() == null || r.sequence() < 0) throw new ContractViolation("invalid sequence");
            instant(r.capturedAt(), "capturedAt");
            instant(r.receivedAt(), "receivedAt");
            require(r.capturedAtSource(), "capturedAtSource");
            require(r.origin(), "origin");
            require(r.quality(), "quality");
            if (r.magneticFluxDensityUT() == null || r.magneticFluxDensityUT().isNaN()
                    || r.magneticFluxDensityUT() < 0) {
                throw new ContractViolation("invalid magneticFluxDensityUT");
            }
        }
        return m;
    }

    public static DeviceStatusMessage parseDeviceStatus(byte[] payload) {
        DeviceStatusMessage m = read(payload, DeviceStatusMessage.class);
        requireSchema(m.schemaVersion());
        require(m.deviceId(), "deviceId");
        require(m.connectivity(), "connectivity");
        instant(m.changedAt(), "changedAt");
        return m;
    }

    public static EdgeStatusMessage parseEdgeStatus(byte[] payload) {
        EdgeStatusMessage m = read(payload, EdgeStatusMessage.class);
        require(m.status(), "status");
        if (m.changedAt() != null) instant(m.changedAt(), "changedAt");
        return m;
    }

    public static PlugStateMessage parsePlugState(byte[] payload) {
        PlugStateMessage m = read(payload, PlugStateMessage.class);
        requireSchema(m.schemaVersion());
        require(m.plugId(), "plugId");
        require(m.state(), "state");
        require(m.source(), "source");
        instant(m.changedAt(), "changedAt");
        return m;
    }

    private static void sameId(Topic topic, String payloadId, String field) {
        if (!topic.id().equals(payloadId)) {
            throw new ContractViolation(field + " " + payloadId + " does not match the topic " + topic.id());
        }
    }

    private static Instant instant(String value, String field) {
        if (value == null) throw new ContractViolation(field + " is required");
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new ContractViolation(field + " is not an ISO-8601 UTC instant");
        }
    }

    private static <T> T read(byte[] payload, Class<T> type) {
        if (payload == null || payload.length == 0) throw new ContractViolation("empty payload");
        try {
            T value = JSON.readValue(payload, type);
            if (value == null) throw new ContractViolation("empty payload");
            return value;
        } catch (IOException e) {
            throw new ContractViolation("malformed " + type.getSimpleName() + ": "
                    + String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
        }
    }

    private static void requireSchema(String version) {
        if (version == null || !SUPPORTED_SCHEMA.matcher(version).matches()) {
            throw new ContractViolation("unsupported schemaVersion: " + version);
        }
    }

    private static void require(String value, String field) {
        if (value == null || value.isBlank()) throw new ContractViolation(field + " is required");
    }
}
