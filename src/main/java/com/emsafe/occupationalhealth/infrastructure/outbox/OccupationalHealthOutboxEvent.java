package com.emsafe.occupationalhealth.infrastructure.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Un hecho de Occupational Health pendiente de entregar a otro servicio ({@code V32}). El id es el
 * {@code eventId} del sobre: el inbox del destino deduplica por él.
 */
@Entity
@Table(name = "occupational_health_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OccupationalHealthOutboxEvent {

    static final int MAX_ERROR_LENGTH = 500;

    @Id
    @Column(length = 36)
    private String id;
    @Column(nullable = false)
    private Long organizationId;
    @Column(nullable = false, length = 64)
    private String eventType;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;
    @Column(nullable = false)
    private Instant occurredAt;
    private Instant publishedAt;
    @Column(nullable = false)
    private int attempts;
    @Column(length = MAX_ERROR_LENGTH)
    private String lastError;

    public OccupationalHealthOutboxEvent(String id, Long organizationId, String eventType, String payload,
                                         Instant occurredAt) {
        this.id = id;
        this.organizationId = organizationId;
        this.eventType = eventType;
        this.payload = payload;
        this.occurredAt = occurredAt;
    }

    public void delivered(Instant now) {
        if (publishedAt == null) publishedAt = now;
        lastError = null;
    }

    /** Fallo que se puede reintentar: queda pendiente. */
    public void failed(String error) {
        attempts++;
        lastError = truncate(error);
    }

    /** Fallo definitivo: se marca para que no encabece la cola, conservando el motivo. */
    public void abandoned(Instant now, String error) {
        attempts++;
        publishedAt = now;
        lastError = truncate("abandoned: " + error);
    }

    private static String truncate(String error) {
        if (error == null) return null;
        return error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error;
    }
}
