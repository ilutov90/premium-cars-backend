package com.premiumcars.autoimport;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.premiumcars.autoimport.AutoImportRunner.CarLinks;
import com.premiumcars.catalog.repo.CarRepository.CarLink;

class CarLinksTest {

    private final CarLinks links = CarLinks.of(List.of(
            new CarLink(9, "https://www.autowini.com/Cars/IC9/cars-detail", "IC9", "Sorento"),
            new CarLink(5, "https://www.autowini.com/Cars/ic9-old/cars-detail", " ic9 ", "Sorento MQ4"),
            new CarLink(3, null, null, "K5")));

    @Test
    void testById_knownAndUnknown_carOrEmpty() {
        assertThat(links.byId(3)).map(CarLink::model).contains("K5");
        assertThat(links.byId(4)).isEmpty();
    }

    @Test
    void testByUrl_exactLink_thatCar() {
        assertThat(links.byUrl("https://www.autowini.com/Cars/ic9-old/cars-detail")).map(CarLink::id).contains(5L);
        assertThat(links.byUrl(null)).isEmpty();
    }

    @Test
    void testByRef_caseAndSpacesIgnored_newestCar() {
        assertThat(links.byRef("Ic9")).map(CarLink::id).contains(9L);
        assertThat(links.byRef(" ")).isEmpty();
        assertThat(links.byRef("IC10")).isEmpty();
    }
}
