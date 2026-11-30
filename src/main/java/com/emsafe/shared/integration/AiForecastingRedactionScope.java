package com.emsafe.shared.integration;

/**
 * Ámbito, por hilo, en el que las evaluaciones que se entreguen a AI Forecasting deben redactarse con
 * la plantilla y no con el LLM. Lo abre la semilla de demo al drenar el historial: son jornadas
 * pasadas que nadie leerá en vivo, y llamar a Gemini por cada una alargaría el arranque y gastaría
 * cuota (el arreglo del PR #31).
 *
 * <p>Era {@code TemplateOnlyRedaction} cuando AI Forecasting vivía aquí. Un {@code ThreadLocal} no
 * cruza la red, así que {@link HttpAiForecastingClient} lo traduce a la cabecera
 * {@code X-Emsafe-Redaction: template}, y el servicio abre allí el mismo ámbito.</p>
 */
public final class AiForecastingRedactionScope {

    private static final ThreadLocal<Boolean> ACTIVE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private AiForecastingRedactionScope() {
    }

    public static void templateOnly(Runnable work) {
        boolean previous = ACTIVE.get();
        ACTIVE.set(Boolean.TRUE);
        try {
            work.run();
        } finally {
            if (previous) ACTIVE.set(Boolean.TRUE);
            else ACTIVE.remove();
        }
    }

    public static boolean isTemplateOnly() {
        return ACTIVE.get();
    }
}
