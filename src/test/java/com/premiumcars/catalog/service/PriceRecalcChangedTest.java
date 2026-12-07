package com.premiumcars.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class PriceRecalcChangedTest {

    private static final BigDecimal TEN_EUR = PriceRecalcService.CHANGED_MIN_DIFF;

    @Test
    void testChanged_WithinTenEuro_KeepsKeptPrice() {
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30010"), "EUR",
                TEN_EUR)).isFalse();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("29990"), "EUR",
                TEN_EUR)).isFalse();
    }

    @Test
    void testChanged_OverTenEuro_TakesNewPrice() {
        assertThat(PriceRecalcService.changed(new BigDecimal("32956"), "EUR", new BigDecimal("30931"), "EUR",
                TEN_EUR)).isTrue();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30011"), "EUR",
                TEN_EUR)).isTrue();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("29989"), "EUR",
                TEN_EUR)).isTrue();
    }

    @Test
    void testChanged_OtherCurrencyOrNoKeptPrice_TakesNewPrice() {
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "USD", new BigDecimal("30000"), "EUR",
                TEN_EUR)).isTrue();
        assertThat(PriceRecalcService.changed(null, null, new BigDecimal("30000"), "EUR", TEN_EUR)).isTrue();
    }

    @Test
    void testChanged_NoMinimum_AnyDifferenceCounts() {
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30001"), "EUR",
                BigDecimal.ZERO)).isTrue();
        assertThat(PriceRecalcService.changed(new BigDecimal("30000"), "EUR", new BigDecimal("30000.00"), "EUR",
                BigDecimal.ZERO)).isFalse();
    }

    @Test
    void testMinDiffIn_OtherCurrency_TenEuroAtTodaysRate() {
        com.premiumcars.pricing.ExchangeRateProvider rates = currency -> switch (currency) {
            case "USD" -> new BigDecimal("0.80");
            default -> throw new IllegalArgumentException(currency);
        };

        assertThat(PriceRecalcService.minDiffIn(TEN_EUR, "USD", rates)).isEqualByComparingTo("12.50");
        assertThat(PriceRecalcService.minDiffIn(TEN_EUR, "EUR", rates)).isEqualByComparingTo("10");
        assertThat(PriceRecalcService.minDiffIn(TEN_EUR, "XYZ", rates)).isEqualByComparingTo("10");
    }
}
