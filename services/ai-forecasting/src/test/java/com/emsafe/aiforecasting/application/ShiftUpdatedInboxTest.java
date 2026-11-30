package com.emsafe.aiforecasting.application;

import com.emsafe.aiforecasting.application.commands.ShiftUpdatedCommand;
import com.emsafe.aiforecasting.domain.model.ForecastingRuleException;
import com.emsafe.aiforecasting.domain.model.WorkerExposureSnapshot;
import org.junit.jupiter.api.Test;

import static com.emsafe.aiforecasting.application.ForecastingTestContext.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * El {@code ShiftUpdated} de Occupational Health tal como llega ahora: por el inbox HTTP, desde el
 * outbox del monolito. Era {@code ShiftUpdatedEventListenerTest}, cuando el listener vivía en el
 * mismo proceso; la traducción evento → cuerpo se prueba ahora en el monolito
 * ({@code ShiftUpdatedOutboxRelayTest}), y aquí lo que hace el inbox con él.
 */
class ShiftUpdatedInboxTest {

    private final ForecastingTestContext ctx = new ForecastingTestContext();

    /** Lo que manda el relay del monolito: la zona como el id decimal de plant_zones. */
    private static ShiftUpdatedCommand relocation(String eventId, String newZoneId, Long newPositionId) {
        return new ShiftUpdatedCommand(eventId, "corr-" + eventId, ORG, 101L, session(101L), newZoneId,
                newPositionId, null);
    }

    @Test
    void movesTheSnapshotToTheDestinationZoneAndPosition() {
        ctx.upsertSnapshot.handle(snapshotCmd("snap-101", 101L, 10L, "1000"));

        ctx.shiftUpdated.handle(relocation("sh-1", "7", 30L));

        WorkerExposureSnapshot s = ctx.snapshots.findBySessionId(session(101L)).orElseThrow();
        assertThat(s.zoneId()).isEqualTo("7");
        assertThat(s.positionId()).isEqualTo(30L);
        // El evento no habla del fin de turno, así que se conserva el que había.
        assertThat(s.plannedShiftEnd()).isEqualTo(at(16, 0));
        assertThat(s.accumulatedIndex()).isEqualByComparingTo("1000");
        assertThat(ctx.processed.isProcessed("sh-1")).isTrue();
    }

    @Test
    void carriesTheEnvelopeSoTheChainStaysTraceable() {
        ctx.seedHighScenario();
        ctx.trigger.handle(warningCmd("w-1", 101L, "7200"));
        int before = ctx.outbox.all().size();

        ctx.shiftUpdated.handle(relocation("sh-1", "7", 30L));

        assertThat(ctx.outbox.all()).hasSizeGreaterThan(before);
        assertThat(ctx.outbox.all().subList(before, ctx.outbox.all().size()))
                .allSatisfy(e -> {
                    assertThat(e.causationId()).isEqualTo("sh-1");
                    assertThat(e.correlationId()).isEqualTo("corr-sh-1");
                });
    }

    @Test
    void aZonelessEventKeepsTheCurrentZone() {
        ctx.upsertSnapshot.handle(snapshotCmd("snap-101", 101L, 10L, "1000"));

        ctx.shiftUpdated.handle(relocation("sh-1", null, 30L));

        assertThat(ctx.snapshots.findBySessionId(session(101L)).orElseThrow().zoneId()).isEqualTo(ZONE);
    }

    /**
     * Una sesión que AI Forecasting no sigue da conflicto (409 por HTTP) y no se marca como
     * procesada. El relay del monolito lo reintenta unas pocas veces y luego lo da por terminado: la
     * reubicación ya ocurrió y no se puede convertir en un error para el SSO.
     */
    @Test
    void anUnknownSessionIsAConflictAndIsNotMarkedProcessed() {
        assertThatThrownBy(() -> ctx.shiftUpdated.handle(relocation("sh-1", "7", 30L)))
                .isInstanceOf(ForecastingRuleException.class)
                .extracting(e -> ((ForecastingRuleException) e).getKind())
                .isEqualTo(ForecastingRuleException.Kind.CONFLICT);
        assertThat(ctx.processed.isProcessed("sh-1")).isFalse();
    }

    @Test
    void aRepeatedEventIsIgnored() {
        ctx.upsertSnapshot.handle(snapshotCmd("snap-101", 101L, 10L, "1000"));
        ctx.shiftUpdated.handle(relocation("sh-1", "7", 30L));

        assertThat(ctx.shiftUpdated.handle(relocation("sh-1", "99", 40L)).duplicate()).isTrue();

        WorkerExposureSnapshot s = ctx.snapshots.findBySessionId(session(101L)).orElseThrow();
        assertThat(s.zoneId()).isEqualTo("7");
        assertThat(s.positionId()).isEqualTo(30L);
    }
}
