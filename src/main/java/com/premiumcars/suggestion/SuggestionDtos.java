package com.premiumcars.suggestion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** The admin API of the post suggestions. */
public final class SuggestionDtos {

    private SuggestionDtos() {
    }

    /** {@code generatedAt} = the last refresh, null before the first one; only the sources with suggestions. */
    public record Suggestions(Instant generatedAt, List<SourceSuggestions> sources) {
    }

    public record SourceSuggestions(String source, List<Item> items) {
    }

    /**
     * A car worth posting: its details, the cover photo's public URL, its place on its site's list and why:
     * the model's demand (inquiries, cars we posted and listings gone from the source in the last 90 days), how far
     * below the average price of its model (year +-1) on that site it is, and a price drop of the last 7 days.
     */
    public record Item(long carId, String slug, String title, String make, String model, Integer year,
                       Integer mileageKm, String fuelType, BigDecimal priceEur, String coverUrl, int rank,
                       BigDecimal score, int inquiries, int posted, int removed, BigDecimal modelAvgPriceEur,
                       BigDecimal belowAvgPct, BigDecimal priceDropEur) {
    }
}
