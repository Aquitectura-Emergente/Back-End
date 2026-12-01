package com.emsafe.aiforecasting.domain.services;

import com.emsafe.aiforecasting.domain.model.CriticalityLevel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Formatos de los textos que lee el SSO, iguales a los del PDF del reporte de cumplimiento (que los
 * guarda tal cual): fechas dd/MM/yyyy, semanas como rango de fechas, separador de miles "," y
 * decimal ".", porcentajes sin decimales sobrantes, unidad µT·s y criticidad en español.
 */
public final class InsightsText {

    public static final String UNIT = "µT·s";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter DAY_ONLY = DateTimeFormatter.ofPattern("dd");

    private InsightsText() {
    }

    /** 22/11/2026. */
    public static String date(LocalDate date) {
        return date == null ? "s/d" : date.format(DAY);
    }

    /**
     * La semana que empieza el lunes {@code start}, como rango: "16–22/11/2026",
     * "30/11–06/12/2026" o "29/12/2025–04/01/2026".
     */
    public static String week(LocalDate start) {
        if (start == null) return "s/d";
        LocalDate end = start.plusDays(6);
        if (start.getYear() != end.getYear()) {
            return start.format(DAY) + "–" + end.format(DAY);
        }
        if (start.getMonth() != end.getMonth()) {
            return start.format(DAY_MONTH) + "–" + end.format(DAY);
        }
        return start.format(DAY_ONLY) + "–" + end.format(DAY);
    }

    /** Índice redondeado con separador de miles: 12,360. */
    public static String index(BigDecimal value) {
        return value == null ? "s/d" : format(value.setScale(0, RoundingMode.HALF_UP), "#,##0");
    }

    /** Un índice con su unidad: "12,360 µT·s". */
    public static String indexWithUnit(BigDecimal value) {
        return index(value) + " " + UNIT;
    }

    /** Un porcentaje ya en escala 0–100, sin decimales sobrantes: "90 %", "3.3 %", "12,117 %". */
    public static String percent(BigDecimal percent) {
        if (percent == null) return "0 %";
        return format(percent, percent.abs().compareTo(BigDecimal.valueOf(100)) >= 0 ? "#,##0" : "#,##0.#") + " %";
    }

    /** Un cociente (0.9) como porcentaje: "90 %". */
    public static String ratio(BigDecimal ratio) {
        return ratio == null ? "s/d" : percent(ratio.movePointRight(2));
    }

    /** "alta", "crítica"… en minúscula, para ir dentro de una frase. */
    public static String criticality(CriticalityLevel level) {
        if (level == null) return "s/d";
        return switch (level) {
            case CRITICAL -> "crítica";
            case HIGH -> "alta";
            case MODERATE -> "moderada";
            case LOW -> "baja";
        };
    }

    private static String format(BigDecimal value, String pattern) {
        DecimalFormat format = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(value);
    }
}
