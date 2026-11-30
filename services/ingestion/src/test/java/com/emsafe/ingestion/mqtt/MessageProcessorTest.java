package com.emsafe.ingestion.mqtt;

import com.emsafe.ingestion.forward.MonolithForwarder;
import com.emsafe.ingestion.forward.MonolithForwarder.Outcome;
import com.emsafe.ingestion.status.IngestionStats;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageProcessorTest {

    private static final String TOPIC = "iot/EMSafe-DOS-01/telemetry";

    /** Responde lo que se le programe y cuenta las llamadas. */
    static final class ScriptedForwarder extends MonolithForwarder {
        final Deque<Outcome> script = new ArrayDeque<>();
        int calls;

        ScriptedForwarder(Outcome... outcomes) {
            super(null, null);
            script.addAll(List.of(outcomes));
        }

        @Override
        public Outcome forward(String topic, byte[] payload) {
            calls++;
            return script.isEmpty() ? Outcome.DELIVERED : script.poll();
        }
    }

    private final IngestionStats stats = new IngestionStats();
    private final List<Long> sleeps = new ArrayList<>();

    private MessageProcessor processor(MonolithForwarder forwarder, int maxServerErrors) {
        return new MessageProcessor(forwarder, stats, sleeps::add, Clock.systemUTC(), maxServerErrors, 30000);
    }

    @Test
    @DisplayName("un mensaje válido se reenvía una vez y se confirma")
    void validMessageIsForwardedOnce() throws IOException {
        ScriptedForwarder forwarder = new ScriptedForwarder(Outcome.DELIVERED);
        assertThat(processor(forwarder, 3).process(TOPIC, telemetry())).isTrue();
        assertThat(forwarder.calls).isEqualTo(1);
        assertThat(stats.delivered()).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    @DisplayName("un mensaje que incumple el contrato se descarta sin llamar al monolito")
    void contractViolationNeverReachesTheMonolith() {
        ScriptedForwarder forwarder = new ScriptedForwarder();
        assertThat(processor(forwarder, 3).process(TOPIC, "{roto".getBytes())).isTrue();
        assertThat(forwarder.calls).isZero();
        assertThat(stats.discardedByContract()).isEqualTo(1);
    }

    @Test
    @DisplayName("con el monolito dormido se reintenta con espera creciente hasta que responde")
    void unavailableMonolithIsRetriedUntilItAnswers() throws IOException {
        ScriptedForwarder forwarder = new ScriptedForwarder(
                Outcome.UNAVAILABLE, Outcome.UNAVAILABLE, Outcome.UNAVAILABLE, Outcome.DELIVERED);
        assertThat(processor(forwarder, 3).process(TOPIC, telemetry())).isTrue();
        assertThat(forwarder.calls).isEqualTo(4);
        assertThat(sleeps).containsExactly(1000L, 2000L, 4000L);
        assertThat(stats.delivered()).isEqualTo(1);
    }

    @Test
    @DisplayName("la espera entre reintentos no pasa del tope")
    void backoffIsCapped() throws IOException {
        ScriptedForwarder forwarder = new ScriptedForwarder();
        for (int i = 0; i < 8; i++) forwarder.script.add(Outcome.UNAVAILABLE);
        processor(forwarder, 3).process(TOPIC, telemetry());
        assertThat(sleeps).last().isEqualTo(30000L);
    }

    @Test
    @DisplayName("un mensaje que siempre da 5xx se descarta al agotar los reintentos y no bloquea la cola")
    void persistentServerErrorIsDroppedAfterRetries() throws IOException {
        ScriptedForwarder forwarder = new ScriptedForwarder();
        for (int i = 0; i < 10; i++) forwarder.script.add(Outcome.SERVER_ERROR);
        assertThat(processor(forwarder, 3).process(TOPIC, telemetry())).isTrue();
        assertThat(forwarder.calls).isEqualTo(4);
        assertThat(stats.droppedAfterRetries()).isEqualTo(1);
        assertThat(stats.delivered()).isZero();
    }

    @Test
    @DisplayName("un 4xx del monolito es definitivo: no se reintenta")
    void rejectionIsFinal() throws IOException {
        ScriptedForwarder forwarder = new ScriptedForwarder(Outcome.REJECTED);
        assertThat(processor(forwarder, 3).process(TOPIC, telemetry())).isTrue();
        assertThat(forwarder.calls).isEqualTo(1);
        assertThat(stats.rejectedByMonolith()).isEqualTo(1);
    }

    @Test
    @DisplayName("si se interrumpe (apagado) no se confirma, para que el broker lo reentregue")
    void interruptedProcessingIsNotAcknowledged() throws IOException {
        ScriptedForwarder forwarder = new ScriptedForwarder(Outcome.UNAVAILABLE);
        MessageProcessor p = new MessageProcessor(forwarder, stats, ms -> {
            throw new InterruptedException();
        }, Clock.systemUTC(), 3, 30000);
        assertThat(p.process(TOPIC, telemetry())).isFalse();
        assertThat(Thread.interrupted()).isTrue();
    }

    private static byte[] telemetry() throws IOException {
        try (InputStream in = MessageProcessorTest.class.getResourceAsStream("/contracts/edge-industrial/telemetry.json")) {
            return in.readAllBytes();
        }
    }
}
