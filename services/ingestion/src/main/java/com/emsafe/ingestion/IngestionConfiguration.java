package com.emsafe.ingestion;

import com.emsafe.ingestion.forward.MonolithForwarder;
import com.emsafe.ingestion.forward.ServiceTokenIssuer;
import com.emsafe.ingestion.mqtt.MessageProcessor;
import com.emsafe.ingestion.mqtt.MqttProperties;
import com.emsafe.ingestion.mqtt.MqttSubscriber;
import com.emsafe.ingestion.status.IngestionStats;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Clock;

@Configuration
public class IngestionConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    IngestionStats ingestionStats() {
        return new IngestionStats();
    }

    @Bean
    ServiceTokenIssuer serviceTokenIssuer(IngestionProperties props, Clock clock) {
        return new ServiceTokenIssuer(props.jwtSecret(), props.serviceName(), clock);
    }

    @Bean
    MonolithForwarder monolithForwarder(IngestionProperties props, ServiceTokenIssuer tokens,
                                        RestClient.Builder restClients) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        // Largo a propósito: si el monolito escaló a cero, la primera petición lo despierta y
        // tarda en responder lo que tarde su arranque en frío.
        factory.setReadTimeout((int) props.requestTimeoutMs());
        RestClient http = restClients.baseUrl(props.monolithUrl()).requestFactory(factory).build();
        return new MonolithForwarder(http, tokens);
    }

    @Bean
    MessageProcessor messageProcessor(MonolithForwarder forwarder, IngestionStats stats, IngestionProperties props,
                                      Clock clock) {
        return new MessageProcessor(forwarder, stats, Thread::sleep, clock, props.maxServerErrorRetries(),
                props.maxBackoffMs());
    }

    /** Se puede apagar ({@code emsafe.mqtt.enabled=false}) para arrancar el servicio sin broker. */
    @Bean
    @ConditionalOnProperty(name = "emsafe.mqtt.enabled", havingValue = "true", matchIfMissing = true)
    MqttSubscriber mqttSubscriber(MqttProperties mqtt, MessageProcessor processor, IngestionStats stats,
                                  IngestionProperties props) {
        return new MqttSubscriber(mqtt, processor, stats, props.queueCapacity());
    }
}
