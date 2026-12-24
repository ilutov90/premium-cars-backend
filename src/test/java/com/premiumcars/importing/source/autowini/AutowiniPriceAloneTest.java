package com.premiumcars.importing.source.autowini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.net.URI;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.premiumcars.importing.SourceAdapter.ListingPrice;
import com.premiumcars.importing.browser.PageRenderer;

class AutowiniPriceAloneTest {

    private static final URI LISTING = URI.create("https://www.autowini.com/Cars/IC4757292/cars-detail");

    @Test
    void testPriceAlone_ApiPriceAndRate_EuroAsAutowiniShowsIt() {
        AutowiniClient client = mock(AutowiniClient.class);
        when(client.itemPrices("IC4757292")).thenReturn(new AutowiniClient.ApiPrices(new BigDecimal("33506"), null));
        when(client.usdToEurRate()).thenReturn(new BigDecimal("0.9231"));
        AutowiniSourceAdapter adapter = new AutowiniSourceAdapter(client, mock(PageRenderer.class));

        assertThat(adapter.readsPriceAlone()).isTrue();
        assertThat(adapter.priceAlone(LISTING)).isEqualTo(new ListingPrice(new BigDecimal("30930"), "EUR"));
        adapter.priceAlone(LISTING);
        verify(client, times(1)).usdToEurRate();
    }

    @ParameterizedTest
    @CsvSource({"4193, 4047", "3533, 3410", "4093, 3950", "30607, 29536", "30468, 29402", "1000, 965"})
    void testPriceAlone_PricesSeenOnAutowini_RoundedUp(BigDecimal usd, BigDecimal euro) {
        AutowiniClient client = mock(AutowiniClient.class);
        when(client.itemPrices("IC4757292")).thenReturn(new AutowiniClient.ApiPrices(usd, null));
        when(client.usdToEurRate()).thenReturn(new BigDecimal("0.965"));
        AutowiniSourceAdapter adapter = new AutowiniSourceAdapter(client, mock(PageRenderer.class));

        assertThat(adapter.priceAlone(LISTING)).isEqualTo(new ListingPrice(euro, "EUR"));
    }

    @Test
    void testPriceAlone_NoRate_StaysUsd() {
        AutowiniClient client = mock(AutowiniClient.class);
        when(client.itemPrices("IC4757292")).thenReturn(new AutowiniClient.ApiPrices(new BigDecimal("33506"), null));
        AutowiniSourceAdapter adapter = new AutowiniSourceAdapter(client, mock(PageRenderer.class));

        assertThat(adapter.priceAlone(LISTING)).isEqualTo(new ListingPrice(new BigDecimal("33506"), "USD"));
    }

    @Test
    void testPriceAlone_NoApiPrice_Null() {
        AutowiniClient client = mock(AutowiniClient.class);
        AutowiniSourceAdapter adapter = new AutowiniSourceAdapter(client, mock(PageRenderer.class));

        assertThat(adapter.priceAlone(LISTING)).isNull();
    }
}
