package com.emsafe.ingestion.contract;

import com.emsafe.ingestion.contract.MqttContract.TopicKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Los ejemplos del contrato son los mismos que comprueba el monolito contra los README de los
 * Edges ({@code ContractFixturesMatchReadmeTest}): copiados en {@code src/test/resources/contracts}.
 */
class MqttContractTest {

    @Test
    @DisplayName("los ejemplos del contrato de los dos Edges son válidos en su tópico")
    void contractExamplesAreValid() throws IOException {
        assertThat(MqttContract.validate("iot/EMSafe-DOS-01/telemetry", fixture("edge-industrial/telemetry.json")))
                .isEqualTo(TopicKind.TELEMETRY);
        assertThat(MqttContract.validate("iot/EMSafe-DOS-01/status", fixture("edge-industrial/device-status.json")))
                .isEqualTo(TopicKind.DEVICE_STATUS);
        assertThat(MqttContract.validate("edge/EDGE-PLANTA-01/status", fixture("edge-industrial/edge-online.json")))
                .isEqualTo(TopicKind.EDGE_STATUS);
        assertThat(MqttContract.validate("edge/EDGE-PLANTA-01/status", fixture("edge-industrial/edge-lwt.json")))
                .isEqualTo(TopicKind.EDGE_STATUS);
        assertThat(MqttContract.validate("iot/EMSafe-DOS-01/telemetry", fixture("edge-hogar/telemetry.json")))
                .isEqualTo(TopicKind.TELEMETRY);
        assertThat(MqttContract.validate("iot/EMSafe-PLUG-01/state", fixture("edge-hogar/plug-state.json")))
                .isEqualTo(TopicKind.PLUG_STATE);
    }

    @Test
    @DisplayName("un tópico ajeno al contrato se ignora sin error")
    void unknownTopicIsIgnored() {
        assertThat(MqttContract.validate("iot/EMSafe-DOS-01/config", "{}".getBytes())).isEqualTo(TopicKind.UNKNOWN);
        assertThat(MqttContract.validate("otro/cosa", "{}".getBytes())).isEqualTo(TopicKind.UNKNOWN);
    }

    @Test
    @DisplayName("el deviceId del mensaje tiene que coincidir con el del tópico")
    void deviceIdMustMatchTopic() throws IOException {
        byte[] payload = fixture("edge-industrial/telemetry.json");
        assertThatThrownBy(() -> MqttContract.validate("iot/OTRO/telemetry", payload))
                .isInstanceOf(ContractViolation.class)
                .hasMessageContaining("does not match the topic");
    }

    @Test
    @DisplayName("JSON roto, esquema no soportado o lecturas vacías incumplen el contrato")
    void malformedMessagesViolateTheContract() throws IOException {
        String ok = new String(fixture("edge-industrial/telemetry.json"), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MqttContract.validate("iot/EMSafe-DOS-01/telemetry", "{no json".getBytes()))
                .isInstanceOf(ContractViolation.class);
        assertThatThrownBy(() -> MqttContract.validate("iot/EMSafe-DOS-01/telemetry",
                ok.replace("\"1.0\"", "\"2.0\"").getBytes()))
                .hasMessageContaining("unsupported schemaVersion");
        assertThatThrownBy(() -> MqttContract.validate("iot/EMSafe-DOS-01/telemetry",
                ok.replaceAll("(?s)\"readings\"\\s*:\\s*\\[.*]", "\"readings\": []").getBytes()))
                .hasMessageContaining("readings is empty");
        assertThatThrownBy(() -> MqttContract.validate("iot/EMSafe-DOS-01/telemetry",
                ok.replace("219.5", "-1").getBytes()))
                .hasMessageContaining("magneticFluxDensityUT");
        assertThatThrownBy(() -> MqttContract.validate("iot/EMSafe-DOS-01/telemetry",
                ok.replace("2026-11-12T15:04:04Z", "ayer").getBytes()))
                .hasMessageContaining("ISO-8601");
    }

    private static byte[] fixture(String name) throws IOException {
        try (InputStream in = MqttContractTest.class.getResourceAsStream("/contracts/" + name)) {
            assertThat(in).as(name).isNotNull();
            return in.readAllBytes();
        }
    }
}
