package com.premiumcars.catalog.repo;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.catalog.domain.Car;
import com.premiumcars.catalog.domain.CarSort;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarStatus;
import com.premiumcars.catalog.domain.PostedFilter;
import com.premiumcars.catalog.domain.PricingInputs;
import com.premiumcars.catalog.web.dto.CarFilter;
import com.premiumcars.pricing.PriceBreakdown;

/** All SQL for the {@code car} table. */
@Repository
public class CarRepository {

    /**
     * A car in a list, with its first photos in order (cover first): "s:" + storage path, or "u:" + the URL of a
     * linked photo; empty when the car has no photos.
     */
    public record CarListRow(Car car, List<String> photoRefs) {

        public CarListRow {
            photoRefs = photoRefs == null ? List.of() : List.copyOf(photoRefs);
        }
    }

    public record CarPage(List<CarListRow> rows, long total) {
    }

    private static final String SELECT_CAR = "SELECT " + CarSearchSql.CAR_COLUMNS + " FROM car c ";

    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final CarRowMapper carMapper;
    private final RowMapper<CarListRow> listRowMapper;

    public CarRepository(JdbcClient jdbc, JsonColumns json) {
        this.jdbc = jdbc;
        this.json = json;
        this.carMapper = new CarRowMapper(json);
        this.listRowMapper = (rs, n) -> {
            java.sql.Array refs = rs.getArray("photo_refs");
            return new CarListRow(carMapper.mapRow(rs, n),
                    refs == null ? List.of() : Arrays.asList((String[]) refs.getArray()));
        };
    }

    // ---------------------------------------------------------------- queries

    /** The car's number when the text is only that ("29538", "№ 29538", "#29538"); null otherwise. */
    public static Long carNumber(String q) {
        return q == null ? null : CarSearchSql.carNumber(q);
    }

    /** The slug in a pasted link to a car's page on our site (".../cars/{slug}"); null when it is not such a link. */
    public static String siteSlug(String q) {
        return q == null ? null : CarSearchSql.siteSlug(q);
    }

    /** The car an admin means by its number ("Обява № {id}") or a link to its page on our site. */
    public Optional<Car> findByNumberOrLink(String q) {
        Long number = carNumber(q);
        if (number != null) {
            return findById(number);
        }
        String slug = siteSlug(q);
        return slug == null ? Optional.empty() : findBySlug(slug);
    }

    public Optional<Car> findById(long id) {
        return jdbc.sql(SELECT_CAR + "WHERE c.id = :id")
                .param("id", id)
                .query(carMapper)
                .optional();
    }

    /** A car with this slug is on the public site (PUBLISHED or RESERVED). */
    public boolean existsPublic(String slug) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM car WHERE slug = :slug AND status IN ('PUBLISHED', 'RESERVED'))""")
                .param("slug", slug)
                .query(Boolean.class)
                .single();
    }

    /** The slug of the public car with this number (id), for the short links in the posts. */
    public Optional<String> findPublicSlug(long id) {
        return jdbc.sql("SELECT slug FROM car WHERE id = :id AND status IN ('PUBLISHED', 'RESERVED')")
                .param("id", id)
                .query(String.class)
                .optional();
    }

    public Optional<Car> findBySlug(String slug) {
        return jdbc.sql(SELECT_CAR + "WHERE c.slug = :slug")
                .param("slug", slug)
                .query(carMapper)
                .optional();
    }

    public Optional<Car> findBySourceUrl(String sourceUrl) {
        return jdbc.sql(SELECT_CAR + "WHERE c.source_url = :sourceUrl")
                .param("sourceUrl", sourceUrl)
                .query(carMapper)
                .optional();
    }

    /** A car of the source by the listing's own id ({@code source_ref}, case ignored): the newest when several. */
    public Optional<Car> findBySourceRef(CarSource source, String sourceRef) {
        if (sourceRef == null || sourceRef.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(SELECT_CAR + "WHERE c.source = :source AND lower(c.source_ref) = lower(:ref)"
                        + " ORDER BY c.id DESC LIMIT 1")
                .param("source", source.name())
                .param("ref", sourceRef.trim())
                .query(carMapper)
                .optional();
    }

    /** The listing's link changed at the source (guazi's carries the km): the car follows it. */
    /**
     * The car's model, as its source names it (the automatic import's menu model).
     *
     * @return true when it changed
     */
    public boolean updateModel(long id, String model) {
        return jdbc.sql("UPDATE car SET model = :model, updated_at = now() WHERE id = :id"
                        + " AND model IS DISTINCT FROM :model")
                .param("model", model)
                .param("id", id)
                .update() == 1;
    }

    /** What a run needs of a car to link a listing to it: its id, link, listing id and model. */
    public record CarLink(long id, String sourceUrl, String sourceRef, String model) {
    }

    /**
     * The source's cars and the cars its listings point at, in one query, newest first (a run's bookkeeping, also
     * over a slow link: not a whole car per listing).
     */
    public List<CarLink> links(CarSource source) {
        return jdbc.sql("""
                        SELECT id, source_url, source_ref, model FROM car
                         WHERE source = :source
                            OR id IN (SELECT car_id FROM auto_import_listing WHERE source = :source AND car_id IS NOT NULL)
                         ORDER BY id DESC""")
                .param("source", source.name())
                .query((rs, n) -> new CarLink(rs.getLong("id"), rs.getString("source_url"),
                        rs.getString("source_ref"), rs.getString("model")))
                .list();
    }

    /** A car whose page was read without its names (autowini's layout change of Nov 2026). */
    /** A car with its source link, for reading its listing again. */
    public record LinkedCar(long id, String sourceUrl) {
    }

    /** The source's cars created since {@code since} with exactly {@code photos} photos, by id. */
    public List<LinkedCar> findWithPhotoCount(CarSource source, java.time.Instant since, int photos) {
        return jdbc.sql("SELECT c.id, c.source_url FROM car c WHERE c.source = :source AND c.created_at >= :since"
                        + " AND c.source_url IS NOT NULL"
                        + " AND (SELECT count(*) FROM car_image i WHERE i.car_id = c.id) = :photos ORDER BY c.id")
                .param("source", source.name())
                .param("since", java.sql.Timestamp.from(since))
                .param("photos", photos)
                .query((rs, n) -> new LinkedCar(rs.getLong("id"), rs.getString("source_url")))
                .list();
    }

    public record UnnamedCar(long id, String sourceUrl, String model, CarStatus status) {
    }

    /** Cars of a source saved with the fallback title "Car" and no make, oldest first. */
    public List<UnnamedCar> findUnnamed(CarSource source) {
        return jdbc.sql("SELECT id, source_url, model, status FROM car WHERE source = :source AND title = 'Car'"
                        + " AND make IS NULL AND source_url IS NOT NULL ORDER BY id")
                .param("source", source.name())
                .query((rs, n) -> new UnnamedCar(rs.getLong("id"), rs.getString("source_url"), rs.getString("model"),
                        CarStatus.valueOf(rs.getString("status"))))
                .list();
    }

    /**
     * Title, make, model and trim of a car still without names; a car an admin has named meanwhile is left alone.
     *
     * @return true when it changed
     */
    public boolean updateNames(long id, String title, String make, String model, String trim) {
        return jdbc.sql("UPDATE car SET title = :title, make = :make, model = :model, trim_level = :trim,"
                        + " updated_at = now() WHERE id = :id AND title = 'Car' AND make IS NULL")
                .param("title", title)
                .param("make", make)
                .param("model", model)
                .param("trim", trim)
                .param("id", id)
                .update() == 1;
    }

    public void updateSourceUrl(long id, String sourceUrl) {
        jdbc.sql("UPDATE car SET source_url = :url WHERE id = :id AND NOT EXISTS"
                        + " (SELECT 1 FROM car o WHERE o.source_url = :url AND o.id <> :id)")
                .param("url", sourceUrl)
                .param("id", id)
                .update();
    }

    /**
     * Cars of a source that are one listing more than once: the same listing id ({@code source_ref}, case
     * ignored), ids oldest first.
     */
    public List<List<Long>> findSameListing(CarSource source) {
        return jdbc.sql("""
                        SELECT array_agg(id ORDER BY id) AS ids FROM car
                        WHERE source = :source AND source_ref IS NOT NULL AND btrim(source_ref) <> ''
                        GROUP BY lower(btrim(source_ref)) HAVING count(*) > 1""")
                .param("source", source.name())
                .query((rs, n) -> List.of((Long[]) rs.getArray("ids").getArray()))
                .list();
    }

    public List<Car> findAll() {
        return jdbc.sql(SELECT_CAR + "ORDER BY c.id").query(carMapper).list();
    }

    /** Every car's id, oldest first; of one source site, or all when {@code source} is null. */
    public List<Long> findIds(CarSource source) {
        return jdbc.sql("SELECT id FROM car" + (source == null ? "" : " WHERE source = :source") + " ORDER BY id")
                .params(source == null ? Map.of() : Map.of("source", source.name()))
                .query(Long.class)
                .list();
    }

    /** A car's kept price in a currency other than euro, with the FOB in euro its breakdown was calculated with. */
    public record KeptFob(long id, java.math.BigDecimal sourcePrice, String sourceCurrency, java.math.BigDecimal fobEur) {
    }

    /** The site's cars priced in another currency than euro whose kept breakdown has a FOB, by id. */
    public List<KeptFob> keptForeignFobs(CarSource source) {
        return jdbc.sql("""
                        SELECT id, source_price, source_currency,
                               (price_breakdown ->> 'carPriceEur')::numeric AS fob_eur
                          FROM car
                         WHERE source = :source AND source_price > 0
                           AND source_currency IS NOT NULL AND source_currency <> 'EUR'
                           AND price_breakdown ->> 'carPriceEur' IS NOT NULL
                         ORDER BY id""")
                .param("source", source.name())
                .query((rs, n) -> new KeptFob(rs.getLong("id"), rs.getBigDecimal("source_price"),
                        rs.getString("source_currency"), rs.getBigDecimal("fob_eur")))
                .list();
    }

    /** The largest id of the cars (of one site, or all when null) created up to {@code at}; 0 when none. */
    public long maxIdCreatedBy(CarSource source, java.time.Instant at) {
        Map<String, Object> params = new java.util.HashMap<>(Map.of("at", java.sql.Timestamp.from(at)));
        if (source != null) {
            params.put("source", source.name());
        }
        Long max = jdbc.sql("SELECT max(id) FROM car WHERE created_at <= :at"
                        + (source == null ? "" : " AND source = :source"))
                .params(params)
                .query(Long.class)
                .single();
        return max == null ? 0 : max;
    }

    /**
     * The ids of the cars (of one site, or all when null) after {@code afterId} up to {@code upToId}, in order: the
     * rest of a price recalculation that was cut.
     */
    public List<Long> findIds(CarSource source, long afterId, long upToId) {
        Map<String, Object> params = new java.util.HashMap<>(Map.of("after", afterId, "upTo", upToId));
        if (source != null) {
            params.put("source", source.name());
        }
        return jdbc.sql("SELECT id FROM car WHERE id > :after AND id <= :upTo"
                        + (source == null ? "" : " AND source = :source") + " ORDER BY id")
                .params(params)
                .query(Long.class)
                .list();
    }

    /** A car as the automatic import checks it at its source. */
    public record CheckedCar(long id, CarStatus status, String make, Integer year, String sourceUrl, String title,
                             String slug, String sourceRef) {
    }

    /** The cars of a source site that have a listing link, for the automatic import's check. */
    public List<CheckedCar> findForSourceCheck(CarSource source) {
        return jdbc.sql("""
                        SELECT id, status, make, model_year, source_url, title, slug, source_ref FROM car
                        WHERE source = :source AND source_url IS NOT NULL ORDER BY id""")
                .param("source", source.name())
                .query((rs, n) -> new CheckedCar(rs.getLong("id"), CarStatus.valueOf(rs.getString("status")),
                        rs.getString("make"), rs.getObject("model_year", Integer.class), rs.getString("source_url"),
                        rs.getString("title"), rs.getString("slug"), rs.getString("source_ref")))
                .list();
    }

    /** The price as the source shows it now (a recalculation that read the listing again). */
    public void updateSourcePrice(long id, BigDecimal price, String currency) {
        jdbc.sql("UPDATE car SET source_price = :price, source_currency = :currency, updated_at = now() WHERE id = :id")
                .param("price", price)
                .param("currency", currency)
                .param("id", id)
                .update();
    }

    public CarPage search(CarFilter filter, Collection<CarStatus> statuses, CarSort sort, int page, int size) {
        return search(CarSearchSql.of(filter, statuses), sort, page, size);
    }

    /** The public cars posted to Instagram, the most recently posted first. */
    public CarPage searchInstagram(Collection<CarStatus> statuses, int page, int size) {
        return search(CarSearchSql.onInstagram(statuses), CarSort.INSTAGRAM_POSTED, page, size);
    }

    /** Like {@link #search}, but the text also matches the source listing's URL and id (admin only). */
    public CarPage searchAdmin(CarFilter filter, Collection<CarStatus> statuses, CarSort sort, int page, int size) {
        return search(CarSearchSql.forAdmin(filter, statuses), sort, page, size);
    }

    /** The admin list: also by source site and by where the car was posted (null = all). */
    public CarPage searchAdmin(CarFilter filter, Collection<CarStatus> statuses, CarSource source,
                               PostedFilter posted, CarSort sort, int page, int size) {
        return search(CarSearchSql.forAdmin(filter, statuses, source, posted), sort, page, size);
    }

    /** How many cars match the admin list's search, source and posted filter, per status. */
    public Map<CarStatus, Long> countAdminByStatus(CarFilter filter, CarSource source, PostedFilter posted) {
        CarSearchSql.Sql sql = CarSearchSql
                .forAdmin(filter, java.util.EnumSet.allOf(CarStatus.class), source, posted).countByStatus();
        Map<CarStatus, Long> out = new java.util.EnumMap<>(CarStatus.class);
        jdbc.sql(sql.text()).params(sql.params())
                .query((rs, n) -> out.put(CarStatus.valueOf(rs.getString("status")), rs.getLong("n")))
                .list();
        return out;
    }

    private CarPage search(CarSearchSql sql, CarSort sort, int page, int size) {
        CarSearchSql.Sql count = sql.count();
        long total = jdbc.sql(count.text()).params(count.params()).query(Long.class).single();
        if (total == 0) {
            return new CarPage(List.of(), 0);
        }
        CarSearchSql.Sql pageSql = sql.page(sort, page, size);
        List<CarListRow> rows = jdbc.sql(pageSql.text()).params(pageSql.params()).query(listRowMapper).list();
        return new CarPage(rows, total);
    }

    public List<String> findMakes(Collection<CarStatus> statuses) {
        return jdbc.sql("""
                        SELECT DISTINCT make FROM car
                        WHERE status IN (:statuses) AND make IS NOT NULL
                        ORDER BY make""")
                .param("statuses", CarSearchSql.names(statuses))
                .query(String.class)
                .list();
    }

    /** make -> its models, of the cars with these statuses (for the catalog's model filter). */
    public Map<String, List<String>> findModels(Collection<CarStatus> statuses) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT DISTINCT make, model FROM car
                        WHERE status IN (:statuses) AND make IS NOT NULL AND model IS NOT NULL AND model <> ''
                        ORDER BY make, model""")
                .param("statuses", CarSearchSql.names(statuses))
                .query((rs, n) -> {
                    out.computeIfAbsent(rs.getString("make"), k -> new ArrayList<>()).add(rs.getString("model"));
                    return null;
                })
                .list();
        return out;
    }

    /**
     * A make + model with its number of cars (all but those taken off the source) and of public ones, for the page
     * that maps our models to the listing sites'.
     */
    public record MakeModelCount(String make, String model, int cars, int publicCars) {
    }

    public List<MakeModelCount> countMakeModels() {
        return jdbc.sql("""
                        SELECT make, model, count(*) AS cars,
                            count(*) FILTER (WHERE status IN ('PUBLISHED', 'RESERVED')) AS public_cars
                        FROM car
                        WHERE make IS NOT NULL AND make <> ''
                            AND model IS NOT NULL AND model <> ''
                        GROUP BY make, model""")
                .query((rs, n) -> new MakeModelCount(rs.getString("make"), rs.getString("model"), rs.getInt("cars"),
                        rs.getInt("public_cars")))
                .list();
    }

    // ---------------------------------------------------------------- writes

    /** Inserts a car and returns its generated id. */
    public long insert(String slug, CarStatus status, CarSource source, String sourceUrl, String sourceRef,
                       String sourceLocation, CarSpecs specs, PricingInputs pricing, BigDecimal totalPriceEur) {
        Map<String, Object> p = specParams(specs, pricing);
        p.put("slug", slug);
        p.put("status", status.name());
        p.put("source", source.name());
        p.put("sourceUrl", sourceUrl);
        p.put("sourceRef", sourceRef);
        p.put("sourceLocation", sourceLocation);
        p.put("totalPriceEur", totalPriceEur);
        return jdbc.sql("""
                        INSERT INTO car (slug, status, source, source_url, source_ref, source_location,
                                         title, make, model, trim_level, model_year, mileage_km,
                                         fuel_type, transmission, drivetrain, engine_cc, engine, power_hp,
                                         battery_kwh, electric_range_km, range_standard, motor_power_kw,
                                         battery_health_pct, euro_standard,
                                         body_type, seats, doors, color, curb_weight_kg, dimensions,
                                         description, specs, features, spec_sheet, inspection,
                                         source_price, source_currency, price_profile, profit_eur, fixed_total_eur,
                                         total_price_eur, created_at, updated_at)
                        VALUES (:slug, :status, :source, :sourceUrl, :sourceRef, :sourceLocation,
                                :title, :make, :model, :trim, :year, :mileageKm,
                                :fuelType, :transmission, :drivetrain, :engineCc, :engine, :powerHp,
                                :batteryKwh, :electricRangeKm, :rangeStandard, :motorPowerKw,
                                :batteryHealthPct, :euroStandard,
                                :bodyType, :seats, :doors, :color, :curbWeightKg, :dimensions,
                                :description, CAST(:specs AS jsonb), CAST(:features AS jsonb),
                                CAST(:sheet AS jsonb), CAST(:inspection AS jsonb),
                                :sourcePrice, :sourceCurrency, :priceProfile, :profitEur, :fixedTotalEur,
                                :totalPriceEur, now(), now())
                        RETURNING id""")
                .params(p)
                .query(Long.class)
                .single();
    }

    /**
     * Replaces all editable fields of a car (not the imported spec sheet, which stays as it was). Returns false
     * when the car does not exist.
     */
    public boolean update(long id, CarSpecs specs, PricingInputs pricing, BigDecimal totalPriceEur) {
        Map<String, Object> p = specParams(specs, pricing);
        p.put("id", id);
        p.put("totalPriceEur", totalPriceEur);
        int rows = jdbc.sql("""
                        UPDATE car SET
                            title = :title, make = :make, model = :model, trim_level = :trim,
                            model_year = :year, mileage_km = :mileageKm,
                            fuel_type = :fuelType, transmission = :transmission, drivetrain = :drivetrain,
                            engine_cc = :engineCc, engine = :engine, power_hp = :powerHp,
                            battery_kwh = :batteryKwh, electric_range_km = :electricRangeKm,
                            range_standard = :rangeStandard, motor_power_kw = :motorPowerKw,
                            battery_health_pct = :batteryHealthPct, euro_standard = :euroStandard,
                            body_type = :bodyType, seats = :seats, doors = :doors, color = :color,
                            curb_weight_kg = :curbWeightKg, dimensions = :dimensions,
                            description = :description, specs = CAST(:specs AS jsonb),
                            features = CAST(:features AS jsonb),
                            source_price = :sourcePrice, source_currency = :sourceCurrency,
                            price_profile = :priceProfile, profit_eur = :profitEur,
                            fixed_total_eur = :fixedTotalEur,
                            total_price_eur = :totalPriceEur, updated_at = now()
                        WHERE id = :id""")
                .params(p)
                .update();
        return rows == 1;
    }

    public void updateSlug(long id, String slug) {
        jdbc.sql("UPDATE car SET slug = :slug WHERE id = :id")
                .param("slug", slug)
                .param("id", id)
                .update();
    }

    /** Sets the status; the first publish also stamps published_at. */
    public void updateStatus(long id, CarStatus status) {
        jdbc.sql("""
                        UPDATE car SET
                            status = :status,
                            published_at = CASE WHEN :publish THEN COALESCE(published_at, now()) ELSE published_at END,
                            updated_at = now()
                        WHERE id = :id""")
                .param("status", status.name())
                .param("publish", status == CarStatus.PUBLISHED)
                .param("id", id)
                .update();
    }

    /** The price and the breakdown it was calculated from (kept: see 013-frozen-prices.sql). */
    public void savePrice(long id, BigDecimal totalPriceEur, PriceBreakdown breakdown) {
        jdbc.sql("UPDATE car SET total_price_eur = :total, price_breakdown = CAST(:breakdown AS jsonb) WHERE id = :id")
                .param("total", totalPriceEur)
                .param("breakdown", json.write(breakdown))
                .param("id", id)
                .update();
    }

    public Optional<PriceBreakdown> findPriceBreakdown(long id) {
        return jdbc.sql("SELECT price_breakdown FROM car WHERE id = :id")
                .param("id", id)
                .query((rs, i) -> Optional.ofNullable(json.read(rs.getString(1), PriceBreakdown.class)))
                .optional()
                .flatMap(o -> o);
    }

    /** Cars saved before prices were kept with their breakdown. */
    public List<Car> findWithoutPriceBreakdown() {
        return jdbc.sql(SELECT_CAR + "WHERE c.price_breakdown IS NULL ORDER BY c.id").query(carMapper).list();
    }

    /** Deletes the car; its images go with it (ON DELETE CASCADE), its inquiries keep a null car_id. */
    public void delete(long id) {
        jdbc.sql("DELETE FROM car WHERE id = :id").param("id", id).update();
    }

    // ---------------------------------------------------------------- helpers

    /** Named parameters shared by INSERT and UPDATE. A HashMap because values may be null. */
    private Map<String, Object> specParams(CarSpecs d, PricingInputs pricing) {
        Map<String, Object> p = new HashMap<>();
        p.put("title", d.title());
        p.put("make", d.make());
        p.put("model", d.model());
        p.put("trim", d.trim());
        p.put("year", d.year());
        p.put("mileageKm", d.mileageKm());
        p.put("fuelType", name(d.fuelType()));
        p.put("transmission", name(d.transmission()));
        p.put("drivetrain", name(d.drivetrain()));
        p.put("engineCc", d.engineCc());
        p.put("engine", d.engine());
        p.put("powerHp", d.powerHp());
        p.put("batteryKwh", d.batteryKwh());
        p.put("electricRangeKm", d.electricRangeKm());
        p.put("rangeStandard", d.rangeStandard());
        p.put("motorPowerKw", d.motorPowerKw());
        p.put("batteryHealthPct", d.batteryHealthPct());
        p.put("euroStandard", d.euroStandard());
        p.put("bodyType", d.bodyType());
        p.put("seats", d.seats());
        p.put("doors", d.doors());
        p.put("color", d.color());
        p.put("curbWeightKg", d.curbWeightKg());
        p.put("dimensions", d.dimensions());
        p.put("description", d.description());
        p.put("specs", json.write(d.extraSpecs()));
        p.put("features", json.write(d.features().stream().map(Enum::name).toList()));
        p.put("sheet", json.write(d.sheet()));
        p.put("inspection", new SqlParameterValue(Types.VARCHAR, json.write(d.inspection())));
        p.put("sourcePrice", pricing.sourcePrice());
        p.put("sourceCurrency", pricing.sourceCurrency());
        p.put("priceProfile", name(pricing.profile()));
        p.put("profitEur", pricing.profitEur());
        p.put("fixedTotalEur", pricing.fixedTotalEur());
        return p;
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    /** The site's drafts that can go on the site: with a final price and at least one photo, by id. */
    public List<Long> findPublishableDraftIds(CarSource source) {
        return jdbc.sql("""
                SELECT c.id FROM car c
                 WHERE c.source = :source AND c.status = 'DRAFT' AND c.total_price_eur IS NOT NULL
                   AND EXISTS (SELECT 1 FROM car_image i WHERE i.car_id = c.id)
                 ORDER BY c.id""")
                .param("source", source.name())
                .query(Long.class)
                .list();
    }
}
