package com.emsafe.aiforecasting.domain;

import com.emsafe.aiforecasting.domain.model.CriticalityLevel;
import com.emsafe.aiforecasting.domain.services.InsightsText;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class InsightsTextTest {

    @Test
    void weeksAreDateRanges() {
        assertThat(InsightsText.week(LocalDate.parse("2026-11-16"))).isEqualTo("16–22/11/2026");
        assertThat(InsightsText.week(LocalDate.parse("2026-11-30"))).isEqualTo("30/11–06/12/2026");
        assertThat(InsightsText.week(LocalDate.parse("2025-12-29"))).isEqualTo("29/12/2025–04/01/2026");
    }

    @Test
    void numbersUseThePdfSeparatorsWithoutSpareDecimals() {
        assertThat(InsightsText.percent(new BigDecimal("90.00"))).isEqualTo("90 %");
        assertThat(InsightsText.percent(new BigDecimal("3.33"))).isEqualTo("3.3 %");
        assertThat(InsightsText.percent(new BigDecimal("12117.4"))).isEqualTo("12,117 %");
        assertThat(InsightsText.ratio(new BigDecimal("0.90"))).isEqualTo("90 %");
        assertThat(InsightsText.indexWithUnit(new BigDecimal("12360.4"))).isEqualTo("12,360 µT·s");
        assertThat(InsightsText.date(LocalDate.parse("2026-11-02"))).isEqualTo("02/11/2026");
    }

    @Test
    void criticalityIsWrittenInSpanish() {
        assertThat(InsightsText.criticality(CriticalityLevel.CRITICAL)).isEqualTo("crítica");
        assertThat(InsightsText.criticality(CriticalityLevel.HIGH)).isEqualTo("alta");
    }
}
