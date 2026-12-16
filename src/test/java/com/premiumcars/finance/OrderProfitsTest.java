package com.premiumcars.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class OrderProfitsTest {

    @Test
    void testSuggested_MarkupAndAgreedAboveSitePrice_AddsTheDifference() {
        assertThat(OrderProfits.suggested(new BigDecimal("1500"), new BigDecimal("25300"), new BigDecimal("25000")))
                .isEqualByComparingTo("1800.00");
    }

    @Test
    void testSuggested_AgreedBelowSitePrice_SubtractsTheDiscount() {
        assertThat(OrderProfits.suggested(new BigDecimal("1500"), new BigDecimal("24500"), new BigDecimal("25000")))
                .isEqualByComparingTo("1000.00");
    }

    @Test
    void testSuggested_NoAgreedPrice_MarkupOnly() {
        assertThat(OrderProfits.suggested(new BigDecimal("1000.456"), null, new BigDecimal("25000")))
                .isEqualTo(new BigDecimal("1000.46"));
    }

    @Test
    void testSuggested_CarGoneButPricesKnown_DifferenceOnly() {
        assertThat(OrderProfits.suggested(null, new BigDecimal("20200"), new BigDecimal("20000")))
                .isEqualByComparingTo("200.00");
    }

    @Test
    void testSuggested_NothingKnown_Null() {
        assertThat(OrderProfits.suggested(null, new BigDecimal("20200"), null)).isNull();
    }
}
