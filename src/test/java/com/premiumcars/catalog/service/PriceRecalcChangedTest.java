package com.premiumcars.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class PriceRecalcChangedTest {

    private static final BigDecimal ONE_PERCENT = PriceRecalcService.CHANGED_MIN_SHARE;

    @Test
    void testChanged_WithinOnePercent_KeepsKeptPrice() {
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30300"), "EUR",
                ONE_PERCENT)).isFalse();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("29700"), "EUR",
                ONE_PERCENT)).isFalse();
    }

    @Test
    void testChanged_OverOnePercent_TakesNewPrice() {
        assertThat(PriceRecalcService.changed(new BigDecimal("32956"), "EUR", new BigDecimal("30931"), "EUR",
                ONE_PERCENT)).isTrue();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30301"), "EUR",
                ONE_PERCENT)).isTrue();
    }

    @Test
    void testChanged_OtherCurrencyOrNoKeptPrice_TakesNewPrice() {
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "USD", new BigDecimal("30000"), "EUR",
                ONE_PERCENT)).isTrue();
        assertThat(PriceRecalcService.changed(null, null, new BigDecimal("30000"), "EUR", ONE_PERCENT)).isTrue();
    }

    @Test
    void testChanged_NoMinimumShare_AnyDifferenceCounts() {
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30001"), "EUR",
                BigDecimal.ZERO)).isTrue();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30000.00"), "EUR",
                BigDecimal.ZERO)).isFalse();
    }
}
