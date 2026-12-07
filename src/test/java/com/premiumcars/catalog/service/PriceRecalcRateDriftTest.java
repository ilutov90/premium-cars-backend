package com.premiumcars.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.premiumcars.catalog.repo.CarRepository.KeptFob;
import com.premiumcars.pricing.ExchangeRateProvider;

class PriceRecalcRateDriftTest {

    private static final ExchangeRateProvider RATES = currency -> switch (currency) {
        case "USD" -> new BigDecimal("0.92");
        case "CAD" -> new BigDecimal("0.66");
        default -> throw new IllegalArgumentException("No rate for " + currency);
    };

    @Test
    void testRateDrifted_FobMovedOverTenEuro_CarListed() {
        List<KeptFob> kept = List.of(
                new KeptFob(1, new BigDecimal("10000"), "USD", new BigDecimal("8800")),
                new KeptFob(2, new BigDecimal("10000"), "USD", new BigDecimal("9189")));

        assertThat(PriceRecalcService.rateDrifted(kept, RATES)).containsExactly(1L, 2L);
    }

    @Test
    void testRateDrifted_FobWithinTenEuro_CarLeftAlone() {
        List<KeptFob> kept = List.of(
                new KeptFob(1, new BigDecimal("10000"), "USD", new BigDecimal("9190")),
                new KeptFob(2, new BigDecimal("20000"), "CAD", new BigDecimal("13200")));

        assertThat(PriceRecalcService.rateDrifted(kept, RATES)).isEmpty();
    }

    @Test
    void testRateDrifted_UnknownCurrencyOrNoKeptFob_CarLeftAlone() {
        List<KeptFob> kept = List.of(
                new KeptFob(1, new BigDecimal("10000"), "XYZ", new BigDecimal("1000")),
                new KeptFob(2, new BigDecimal("10000"), "USD", BigDecimal.ZERO),
                new KeptFob(3, new BigDecimal("20000"), "CAD", new BigDecimal("12000")));

        assertThat(PriceRecalcService.rateDrifted(kept, RATES)).containsExactly(3L);
    }
}
