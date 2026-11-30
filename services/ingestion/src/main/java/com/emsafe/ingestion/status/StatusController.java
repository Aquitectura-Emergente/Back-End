package com.emsafe.ingestion.status;

import com.emsafe.ingestion.mqtt.MqttSubscriber;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * {@code GET /status}: diagnóstico sin datos sensibles (contadores y si hay conexión al broker).
 * En Azure la app no tiene ingress, así que solo se consulta en local o por
 * {@code az containerapp exec}.
 */
@RestController
public class StatusController {

    private final IngestionStats stats;
    private final ObjectProvider<MqttSubscriber> subscriber;

    public StatusController(IngestionStats stats, ObjectProvider<MqttSubscriber> subscriber) {
        this.stats = stats;
        this.subscriber = subscriber;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        MqttSubscriber s = subscriber.getIfAvailable();
        return stats.snapshot(s == null ? 0 : s.queued());
    }
}
