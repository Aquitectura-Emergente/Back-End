package com.emsafe.ingestion.mqtt;

import com.emsafe.ingestion.contract.ContractViolation;
import com.emsafe.ingestion.contract.MqttContract;
import com.emsafe.ingestion.contract.MqttContract.TopicKind;
import com.emsafe.ingestion.forward.MonolithForwarder;
import com.emsafe.ingestion.forward.MonolithForwarder.Outcome;
import com.emsafe.ingestion.status.IngestionStats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;

/**
 * Decide qué pasa con cada mensaje: validar el contrato, reenviarlo y, según la respuesta,
 * reintentar o darlo por terminado. Separado del cliente MQTT para poder probarlo sin broker.
 *
 * <p><b>Cuándo se confirma (PUBACK) un mensaje:</b> solo cuando ya no hay nada más que hacer con
 * él —entregado, descartado por contrato, rechazado por el monolito o agotados los reintentos—.
 * Mientras el monolito no responde, el mensaje <b>no</b> se confirma y la cola espera: así un
 * monolito dormido o reiniciándose no hace perder lecturas.</p>
 */
public class MessageProcessor {

    private static final Logger log = LoggerFactory.getLogger(MessageProcessor.class);

    /** Pausa entre reintentos; inyectable para que los tests no duerman. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final MonolithForwarder forwarder;
    private final IngestionStats stats;
    private final Sleeper sleeper;
    private final Clock clock;
    private final int maxServerErrorRetries;
    private final long maxBackoffMs;

    public MessageProcessor(MonolithForwarder forwarder, IngestionStats stats, Sleeper sleeper, Clock clock,
                            int maxServerErrorRetries, long maxBackoffMs) {
        this.forwarder = forwarder;
        this.stats = stats;
        this.sleeper = sleeper;
        this.clock = clock;
        this.maxServerErrorRetries = maxServerErrorRetries;
        this.maxBackoffMs = maxBackoffMs;
    }

    /**
     * Procesa un mensaje hasta terminarlo. Bloquea mientras haya que reintentar.
     *
     * @return {@code true} si el mensaje terminó y se puede confirmar al broker; {@code false} solo
     * si el hilo se interrumpió (apagado), y entonces el broker lo reentregará.
     */
    public boolean process(String topic, byte[] payload) {
        stats.received();
        TopicKind kind;
        try {
            kind = MqttContract.validate(topic, payload);
        } catch (ContractViolation e) {
            log.warn("Discarding message on {}: {}", topic, e.getMessage());
            stats.discardedByContract(topic + ": " + e.getMessage());
            return true;
        }
        if (kind == TopicKind.UNKNOWN) {
            log.debug("Ignoring message on {}", topic);
            return true;
        }

        long backoff = 1000;
        int serverErrors = 0;
        while (true) {
            Outcome outcome = forwarder.forward(topic, payload);
            switch (outcome) {
                case DELIVERED -> {
                    stats.delivered(clock.instant());
                    return true;
                }
                case REJECTED -> {
                    stats.rejectedByMonolith(topic);
                    return true;
                }
                case SERVER_ERROR -> {
                    serverErrors++;
                    if (serverErrors > maxServerErrorRetries) {
                        log.error("Dropping message on {} after {} server errors", topic, serverErrors);
                        stats.droppedAfterRetries(topic);
                        return true;
                    }
                    stats.retried("server error forwarding " + topic);
                }
                case UNAVAILABLE -> stats.retried("monolith unavailable");
            }
            try {
                sleeper.sleep(backoff);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            backoff = Math.min(backoff * 2, maxBackoffMs);
        }
    }
}
