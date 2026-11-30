package com.emsafe.ingestion.status;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Contadores de diagnóstico que expone {@code GET /status}. */
public class IngestionStats {

    private final AtomicLong received = new AtomicLong();
    private final AtomicLong delivered = new AtomicLong();
    private final AtomicLong discardedByContract = new AtomicLong();
    private final AtomicLong rejectedByMonolith = new AtomicLong();
    private final AtomicLong droppedAfterRetries = new AtomicLong();
    private final AtomicLong retries = new AtomicLong();
    private final AtomicReference<String> lastError = new AtomicReference<>();
    private final AtomicReference<Instant> lastDeliveredAt = new AtomicReference<>();
    private volatile boolean connected;

    public void received() { received.incrementAndGet(); }
    public void delivered(Instant at) { delivered.incrementAndGet(); lastDeliveredAt.set(at); }
    public void discardedByContract(String reason) { discardedByContract.incrementAndGet(); lastError.set(reason); }
    public void rejectedByMonolith(String topic) { rejectedByMonolith.incrementAndGet(); lastError.set("rejected: " + topic); }
    public void droppedAfterRetries(String topic) { droppedAfterRetries.incrementAndGet(); lastError.set("dropped after retries: " + topic); }
    public void retried(String reason) { retries.incrementAndGet(); lastError.set(reason); }
    public void connected(boolean value) { connected = value; }

    public long delivered() { return delivered.get(); }
    public long discardedByContract() { return discardedByContract.get(); }
    public long rejectedByMonolith() { return rejectedByMonolith.get(); }
    public long droppedAfterRetries() { return droppedAfterRetries.get(); }
    public long retries() { return retries.get(); }

    public Map<String, Object> snapshot(int queued) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("brokerConnected", connected);
        m.put("received", received.get());
        m.put("delivered", delivered.get());
        m.put("queued", queued);
        m.put("discardedByContract", discardedByContract.get());
        m.put("rejectedByMonolith", rejectedByMonolith.get());
        m.put("droppedAfterRetries", droppedAfterRetries.get());
        m.put("retries", retries.get());
        m.put("lastDeliveredAt", lastDeliveredAt.get());
        m.put("lastError", lastError.get());
        return m;
    }
}
