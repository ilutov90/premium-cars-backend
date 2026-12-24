package com.premiumcars.importing;

import java.math.BigDecimal;
import java.util.List;

import com.premiumcars.catalog.domain.CarSpecs;

/**
 * Data extracted from a source page, before it becomes a draft car.
 *
 * @param sourceRef      listing id on the source site (e.g. "60182282", "IC4960158")
 * @param sourceLocation city/region at the source (admin only)
 * @param price          price on the page, or null when not shown
 * @param currency       currency of {@code price}
 * @param photoTotal     how many photos the source says the listing has, when it may show us fewer; 0 = it may have
 *                       more than these, how many is not known; null = these are all as far as known
 * @param warnings       things the admin should check, e.g. "battery capacity not found"
 */
public record ImportedCar(
        String sourceRef,
        String sourceLocation,
        CarSpecs specs,
        BigDecimal price,
        String currency,
        List<String> imageUrls,
        List<String> warnings,
        Integer photoTotal
) {

    public ImportedCar {
        imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public ImportedCar(String sourceRef, String sourceLocation, CarSpecs specs, BigDecimal price, String currency,
                       List<String> imageUrls, List<String> warnings) {
        this(sourceRef, sourceLocation, specs, price, currency, imageUrls, warnings, null);
    }
}
