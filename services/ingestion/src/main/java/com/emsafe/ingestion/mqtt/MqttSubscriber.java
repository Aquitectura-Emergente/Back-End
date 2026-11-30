package com.emsafe.ingestion.mqtt;

import com.emsafe.ingestion.status.IngestionStats;
import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Cliente MQTT v5 (Paho) de la ingesta.
 *
 * <h2>Las tres diferencias con el suscriptor que tenía el monolito</h2>
 * <ol>
 *   <li><b>Confirmación manual.</b> {@code setManualAcks(true)}: el PUBACK sale cuando
 *       {@link MessageProcessor} da el mensaje por terminado, no al recibirlo. Antes se confirmaba
 *       siempre, y un fallo al guardar perdía la lectura.</li>
 *   <li><b>Sesión persistente</b> ({@code cleanStart=false} por defecto). Si el servicio se cae,
 *       el broker guarda lo que llegue mientras tanto y lo reentrega al volver.</li>
 *   <li><b>Un hilo de trabajo propio.</b> El callback de Paho solo encola; el reenvío, que puede
 *       esperar a que el monolito despierte (~50 s en frío), corre aparte. Si la cola se llena, el
 *       callback espera: es contrapresión, el broker deja de mandar hasta que haya hueco.</li>
 * </ol>
 * El orden se conserva: un solo hilo procesa los mensajes en el orden en que llegaron.
 */
public class MqttSubscriber implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(MqttSubscriber.class);

    private record Received(String topic, byte[] payload, int id, int qos) {
    }

    private final com.emsafe.ingestion.mqtt.MqttProperties config;
    private final MessageProcessor processor;
    private final IngestionStats stats;
    private final BlockingQueue<Received> queue;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "mqtt-connect");
        t.setDaemon(true);
        return t;
    });
    private Thread worker;
    private volatile MqttAsyncClient client;
    private volatile boolean running;

    public MqttSubscriber(com.emsafe.ingestion.mqtt.MqttProperties config, MessageProcessor processor,
                          IngestionStats stats, int queueCapacity) {
        this.config = config;
        this.processor = processor;
        this.stats = stats;
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
    }

    public int queued() {
        return queue.size();
    }

    @Override
    public void start() {
        running = true;
        worker = new Thread(this::work, "ingestion-worker");
        worker.setDaemon(true);
        worker.start();
        try {
            client = new MqttAsyncClient(config.serverUri(), config.clientId(), new MemoryPersistence());
            client.setManualAcks(true);
            client.setCallback(new Callback());
        } catch (MqttException e) {
            log.error("Invalid MQTT configuration ({}): {}", config.serverUri(), e.getMessage());
            return;
        }
        log.info("Ingestion connecting to {} as {} (cleanStart={})", config.serverUri(), config.clientId(),
                config.cleanStart());
        scheduler.execute(() -> connect(1000));
    }

    private void connect(long delayMs) {
        if (!running) return;
        try {
            client.connect(options()).waitForCompletion(15000);
        } catch (MqttException e) {
            long next = Math.min(delayMs * 2, config.maxReconnectDelayMs());
            log.warn("MQTT broker {} not available ({}); retrying in {} ms", config.serverUri(), e.getMessage(), delayMs);
            scheduler.schedule(() -> connect(next), delayMs, TimeUnit.MILLISECONDS);
        }
    }

    private MqttConnectionOptions options() {
        MqttConnectionOptions o = new MqttConnectionOptions();
        o.setCleanStart(config.cleanStart());
        if (!config.cleanStart()) {
            o.setSessionExpiryInterval(config.sessionExpirySeconds());
        }
        o.setAutomaticReconnect(true);
        o.setAutomaticReconnectDelay(1, (int) Math.max(1, config.maxReconnectDelayMs() / 1000));
        o.setConnectionTimeout(10);
        o.setKeepAliveInterval(30);
        if (config.username() != null && !config.username().isBlank()) {
            o.setUserName(config.username());
            if (config.password() != null) o.setPassword(config.password().getBytes(StandardCharsets.UTF_8));
        }
        return o;
    }

    private void subscribe() {
        MqttAsyncClient c = client;
        if (c == null || !c.isConnected()) return;
        try {
            subscribe(c, com.emsafe.ingestion.mqtt.MqttProperties.SHARED_SUBSCRIPTIONS.toArray(String[]::new));
            subscribe(c, com.emsafe.ingestion.mqtt.MqttProperties.RETAINED_SYNC_SUBSCRIPTIONS.toArray(String[]::new));
            scheduler.schedule(this::unsubscribeRetainedSync, config.retainedSyncMs(), TimeUnit.MILLISECONDS);
        } catch (MqttException e) {
            log.warn("Could not subscribe: {}", e.getMessage());
        }
    }

    private static void subscribe(MqttAsyncClient c, String[] filters) throws MqttException {
        int[] qos = new int[filters.length];
        java.util.Arrays.fill(qos, com.emsafe.ingestion.mqtt.MqttProperties.QOS);
        c.subscribe(filters, qos).waitForCompletion(10000);
        log.info("Subscribed to {}", String.join(", ", filters));
    }

    private void unsubscribeRetainedSync() {
        MqttAsyncClient c = client;
        if (c == null || !c.isConnected()) return;
        try {
            c.unsubscribe(com.emsafe.ingestion.mqtt.MqttProperties.RETAINED_SYNC_SUBSCRIPTIONS.toArray(String[]::new));
        } catch (MqttException e) {
            log.debug("Could not unsubscribe retained sync: {}", e.getMessage());
        }
    }

    private void work() {
        while (running) {
            Received m;
            try {
                m = queue.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            boolean finished;
            try {
                finished = processor.process(m.topic(), m.payload());
            } catch (RuntimeException e) {
                // Un fallo inesperado no debe matar al hilo: se registra y el mensaje se da por
                // terminado para no atascar la cola con él.
                log.error("Unexpected error processing {}: {}", m.topic(), e.toString());
                finished = true;
            }
            if (finished) ack(m);
        }
    }

    private void ack(Received m) {
        if (m.qos() == 0) return;
        MqttAsyncClient c = client;
        if (c == null) return;
        try {
            c.messageArrivedComplete(m.id(), m.qos());
        } catch (MqttException | RuntimeException e) {
            // Sesión reconectada entre medias: el broker reentregará y el monolito deduplica.
            log.debug("Could not acknowledge message {} on {}: {}", m.id(), m.topic(), e.toString());
        }
    }

    @Override
    public void stop() {
        running = false;
        scheduler.shutdownNow();
        if (worker != null) worker.interrupt();
        MqttAsyncClient c = client;
        if (c == null) return;
        try {
            if (c.isConnected()) c.disconnect().waitForCompletion(2000);
            c.close();
        } catch (MqttException e) {
            log.debug("MQTT close: {}", e.getMessage());
        }
        stats.connected(false);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private final class Callback implements MqttCallback {
        @Override
        public void disconnected(MqttDisconnectResponse response) {
            stats.connected(false);
            log.warn("Disconnected from MQTT broker: {}", response == null ? "" : response.getReasonString());
        }

        @Override
        public void mqttErrorOccurred(MqttException exception) {
            log.warn("MQTT error: {}", exception.getMessage());
        }

        @Override
        public void messageArrived(String topic, MqttMessage message) throws InterruptedException {
            queue.put(new Received(topic, message.getPayload(), message.getId(), message.getQos()));
        }

        @Override
        public void deliveryComplete(IMqttToken token) {
        }

        @Override
        public void connectComplete(boolean reconnect, String serverURI) {
            stats.connected(true);
            log.info("Connected to MQTT broker {}{}", serverURI, reconnect ? " (reconnect)" : "");
            scheduler.execute(MqttSubscriber.this::subscribe);
        }

        @Override
        public void authPacketArrived(int reasonCode, MqttProperties properties) {
        }
    }
}
