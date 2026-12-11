package com.premiumcars.suggestion;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * SQL of the post suggestions ({@code post_suggestion}, {@code post_suggestion_dismissed}) and of the few aggregate
 * queries a refresh reads: the published cars, and per make + model the inquiries, posts and removed listings.
 */
@Repository
public class SuggestionRepository {

    /** A published car with a final price, as a refresh compares it; the flags say whether it may be suggested. */
    public record CarRow(long id, String source, String make, String model, Integer year, Integer mileageKm,
                         BigDecimal priceEur, boolean hasImage, boolean posted, boolean scheduled, boolean dismissed) {
    }

    /** A count per make and model as stored (the caller folds the spellings into one key). */
    public record NameCount(String make, String model, int count) {
    }

    /** A suggestion to store. */
    public record NewSuggestion(String source, long carId, int rank, double score, int inquiries, int posted,
                                int removed, BigDecimal modelAvgPriceEur, BigDecimal belowAvgPct,
                                BigDecimal priceDropEur) {
    }

    /** A stored suggestion whose car is still worth suggesting, with the car's details and cover reference. */
    public record ItemRow(String source, long carId, String slug, String title, String make, String model,
                          Integer year, Integer mileageKm, String fuelType, BigDecimal priceEur, String coverRef,
                          int rank, BigDecimal score, int inquiries, int posted, int removed,
                          BigDecimal modelAvgPriceEur, BigDecimal belowAvgPct, BigDecimal priceDropEur) {
    }

    /** Posted anywhere through the panel, or waiting as a scheduled post. */
    private static final String POSTED = """
            (EXISTS (SELECT 1 FROM social_post p WHERE p.car_id = c.id)
             OR EXISTS (SELECT 1 FROM mobile_bg_listing m WHERE m.car_id = c.id)
             OR EXISTS (SELECT 1 FROM cars_bg_listing b WHERE b.car_id = c.id))""";
    private static final String SCHEDULED =
            "EXISTS (SELECT 1 FROM scheduled_post s WHERE s.car_id = c.id AND s.status = 'SCHEDULED')";
    /** Turned down since {@code :dismissedSince}, and the price is not lower than then. */
    private static final String DISMISSED = """
            EXISTS (SELECT 1 FROM post_suggestion_dismissed d WHERE d.car_id = c.id
                    AND d.dismissed_at > :dismissedSince
                    AND (d.price_eur IS NULL OR c.total_price_eur >= d.price_eur))""";

    private static final String INSERT = """
            INSERT INTO post_suggestion (source, car_id, rank, score, inquiries, posted, removed, model_avg_price_eur,
                                         below_avg_pct, price_drop_eur, generated_at)
            VALUES (:source, :carId, :rank, :score, :inquiries, :posted, :removed, :avg, :below, :drop, :at)""";

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate batch;

    public SuggestionRepository(JdbcClient jdbc, NamedParameterJdbcTemplate batch) {
        this.jdbc = jdbc;
        this.batch = batch;
    }

    /** Every published car with a final price (the comparison set), flagged. */
    public List<CarRow> publishedCars(Instant dismissedSince) {
        return jdbc.sql("""
                        SELECT c.id, c.source, c.make, c.model, c.model_year, c.mileage_km, c.total_price_eur,
                               EXISTS (SELECT 1 FROM car_image i WHERE i.car_id = c.id) AS has_image,
                               %s AS posted, %s AS scheduled, %s AS dismissed
                        FROM car c
                        WHERE c.status = 'PUBLISHED' AND c.total_price_eur IS NOT NULL""".formatted(
                        POSTED, SCHEDULED, DISMISSED))
                .param("dismissedSince", utc(dismissedSince))
                .query((rs, n) -> new CarRow(rs.getLong("id"), rs.getString("source"), rs.getString("make"),
                        rs.getString("model"), (Integer) rs.getObject("model_year"),
                        (Integer) rs.getObject("mileage_km"), rs.getBigDecimal("total_price_eur"),
                        rs.getBoolean("has_image"), rs.getBoolean("posted"), rs.getBoolean("scheduled"),
                        rs.getBoolean("dismissed")))
                .list();
    }

    /** Inquiries about a car or a search (053's facts) since then, per make and model (model null = the make). */
    public List<NameCount> inquiries(Instant since) {
        return counts("""
                SELECT car_make AS make, car_model AS model, count(*) AS n FROM inquiry
                WHERE created_at >= :since AND car_kind IN ('CAR', 'SEARCH') AND car_make IS NOT NULL
                GROUP BY car_make, car_model""", since);
    }

    /** Existing cars posted through the panel since then, per make and model. */
    public List<NameCount> posted(Instant since) {
        return counts("""
                SELECT c.make, c.model, count(*) AS n FROM car c
                JOIN (SELECT car_id FROM social_post WHERE created_at >= :since
                      UNION SELECT car_id FROM mobile_bg_listing WHERE published_at >= :since
                      UNION SELECT car_id FROM cars_bg_listing WHERE published_at >= :since) p ON p.car_id = c.id
                WHERE c.make IS NOT NULL
                GROUP BY c.make, c.model""", since);
    }

    /** Listings gone from the source sites since then (not those only out of the filters), per make and model. */
    public List<NameCount> removed(Instant since) {
        return counts("""
                SELECT make, model, count(*) AS n FROM auto_import_removed
                WHERE removed_at >= :since AND NOT out_of_filters AND make IS NOT NULL
                GROUP BY make, model""", since);
    }

    /** car id -> how much the newest recalculation since then lowered its price, for the cars it lowered. */
    public Map<Long, BigDecimal> priceDrops(Instant since) {
        Map<Long, BigDecimal> out = new HashMap<>();
        jdbc.sql("""
                        SELECT car_id, price_drop FROM (
                            SELECT DISTINCT ON (i.car_id) i.car_id, i.old_price_eur - i.new_price_eur AS price_drop
                            FROM price_recalc_item i JOIN price_recalc_run r ON r.id = i.run_id
                            WHERE i.kind = 'CHANGED' AND i.car_id IS NOT NULL AND r.started_at >= :since
                            ORDER BY i.car_id, r.started_at DESC, i.id DESC) newest
                        WHERE price_drop > 0""")
                .param("since", utc(since))
                .query((rs, n) -> out.put(rs.getLong("car_id"), rs.getBigDecimal("price_drop")))
                .list();
        return out;
    }

    /** Replaces every stored suggestion with these. */
    @Transactional
    public void replaceAll(List<NewSuggestion> rows, Instant generatedAt) {
        jdbc.sql("DELETE FROM post_suggestion").update();
        if (rows.isEmpty()) {
            return;
        }
        OffsetDateTime at = utc(generatedAt);
        MapSqlParameterSource[] params = rows.stream().map(r -> new MapSqlParameterSource()
                .addValue("source", r.source())
                .addValue("carId", r.carId())
                .addValue("rank", r.rank())
                .addValue("score", BigDecimal.valueOf(r.score()).setScale(4, java.math.RoundingMode.HALF_UP))
                .addValue("inquiries", r.inquiries())
                .addValue("posted", r.posted())
                .addValue("removed", r.removed())
                .addValue("avg", r.modelAvgPriceEur(), Types.NUMERIC)
                .addValue("below", r.belowAvgPct(), Types.NUMERIC)
                .addValue("drop", r.priceDropEur(), Types.NUMERIC)
                .addValue("at", at)).toArray(MapSqlParameterSource[]::new);
        batch.batchUpdate(INSERT, params);
    }

    public boolean isEmpty() {
        return !jdbc.sql("SELECT EXISTS (SELECT 1 FROM post_suggestion)").query(Boolean.class).single();
    }

    public Optional<Instant> generatedAt() {
        return jdbc.sql("SELECT max(generated_at) FROM post_suggestion")
                .query((rs, n) -> {
                    OffsetDateTime at = rs.getObject(1, OffsetDateTime.class);
                    return Optional.ofNullable(at == null ? null : at.toInstant());
                })
                .single();
    }

    /**
     * The stored suggestions whose car is still published with a price and photos, not posted, scheduled or
     * dismissed since then: by source and rank.
     */
    public List<ItemRow> items(Instant dismissedSince) {
        return jdbc.sql("""
                        SELECT s.source, s.car_id, c.slug, c.title, c.make, c.model, c.model_year, c.mileage_km,
                               c.fuel_type, c.total_price_eur, cover.ref AS cover_ref, s.rank, s.score, s.inquiries,
                               s.posted, s.removed, s.model_avg_price_eur, s.below_avg_pct, s.price_drop_eur
                        FROM post_suggestion s
                        JOIN car c ON c.id = s.car_id
                        JOIN LATERAL (
                            SELECT COALESCE('s:' || i.storage_path, 'u:' || i.source_url) AS ref
                            FROM car_image i WHERE i.car_id = c.id
                            ORDER BY i.position, i.id LIMIT 1) cover ON true
                        WHERE c.status = 'PUBLISHED' AND c.total_price_eur IS NOT NULL
                          AND NOT %s AND NOT %s AND NOT %s
                        ORDER BY s.source, s.rank""".formatted(POSTED, SCHEDULED, DISMISSED))
                .param("dismissedSince", utc(dismissedSince))
                .query((rs, n) -> new ItemRow(rs.getString("source"), rs.getLong("car_id"), rs.getString("slug"),
                        rs.getString("title"), rs.getString("make"), rs.getString("model"),
                        (Integer) rs.getObject("model_year"), (Integer) rs.getObject("mileage_km"),
                        rs.getString("fuel_type"), rs.getBigDecimal("total_price_eur"), rs.getString("cover_ref"),
                        rs.getInt("rank"), rs.getBigDecimal("score"), rs.getInt("inquiries"), rs.getInt("posted"),
                        rs.getInt("removed"), rs.getBigDecimal("model_avg_price_eur"),
                        rs.getBigDecimal("below_avg_pct"), rs.getBigDecimal("price_drop_eur")))
                .list();
    }

    /** Records the admin's "not now" with the car's current price; false when there is no such car. */
    public boolean dismiss(long carId, String by, Instant at) {
        return jdbc.sql("""
                        INSERT INTO post_suggestion_dismissed (car_id, price_eur, dismissed_at, dismissed_by)
                        SELECT id, total_price_eur, :at, :by FROM car WHERE id = :id
                        ON CONFLICT (car_id) DO UPDATE SET price_eur = EXCLUDED.price_eur,
                            dismissed_at = EXCLUDED.dismissed_at, dismissed_by = EXCLUDED.dismissed_by""")
                .param("id", carId)
                .param("at", utc(at))
                .param("by", by == null ? null : by.length() > 50 ? by.substring(0, 50) : by, Types.VARCHAR)
                .update() > 0;
    }

    private List<NameCount> counts(String sql, Instant since) {
        return jdbc.sql(sql)
                .param("since", utc(since))
                .query((rs, n) -> new NameCount(rs.getString("make"), rs.getString("model"), rs.getInt("n")))
                .list();
    }

    private static OffsetDateTime utc(Instant at) {
        return OffsetDateTime.ofInstant(at, java.time.ZoneOffset.UTC);
    }
}
