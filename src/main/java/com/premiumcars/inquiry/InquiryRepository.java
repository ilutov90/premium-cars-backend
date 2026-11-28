package com.premiumcars.inquiry;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.inquiry.InquiryDtos.CarCount;
import com.premiumcars.inquiry.InquiryDtos.CarFactCount;
import com.premiumcars.inquiry.InquiryDtos.EngineCount;
import com.premiumcars.inquiry.InquiryDtos.Count;
import com.premiumcars.inquiry.InquiryDtos.Funnel;
import com.premiumcars.inquiry.InquiryDtos.WeekCount;

/** All SQL for the {@code inquiry} table. */
@Repository
public class InquiryRepository {

    private static final String SELECT = """
            SELECT i.id, i.car_id, c.title AS car_title, c.slug AS car_slug, i.name, i.phone, i.email,
                   i.message, i.status, i.created_at, i.heard_from, i.utm_source, i.utm_medium, i.utm_campaign,
                   i.utm_content, i.landing_path, i.referrer
            FROM inquiry i
            LEFT JOIN car c ON c.id = i.car_id
            """;

    private static final RowMapper<Inquiry> MAPPER = (rs, n) -> {
        OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
        return new Inquiry(
                rs.getLong("id"),
                rs.getObject("car_id", Long.class),
                rs.getString("car_title"),
                rs.getString("car_slug"),
                rs.getString("name"),
                rs.getString("phone"),
                rs.getString("email"),
                rs.getString("message"),
                Inquiry.Status.valueOf(rs.getString("status")),
                created == null ? null : created.toInstant(),
                rs.getString("heard_from") == null ? null : HeardFrom.valueOf(rs.getString("heard_from")),
                new Attribution(rs.getString("utm_source"), rs.getString("utm_medium"), rs.getString("utm_campaign"),
                        rs.getString("utm_content"), rs.getString("landing_path"), rs.getString("referrer")));
    };

    /** Days are Sofia days: the report's "from" / "to" and its weeks follow the business's clock. */
    private static final String LOCAL_DAY = "(i.created_at AT TIME ZONE 'Europe/Sofia')::date";
    private static final String PERIOD = "WHERE " + LOCAL_DAY + " BETWEEN :from AND :to ";

    private final JdbcClient jdbc;

    public InquiryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(Long carId, String name, String phone, String email, String message, HeardFrom heardFrom,
                       Attribution attribution, InquiryCarFacts facts) {
        Attribution a = attribution == null ? Attribution.NONE : attribution;
        InquiryCarFacts f = facts == null ? InquiryCarFacts.UNKNOWN : facts;
        Map<String, Object> p = new HashMap<>();
        putFacts(p, f);
        p.put("carId", carId);
        p.put("name", name);
        p.put("phone", phone);
        p.put("email", email);
        p.put("message", message);
        p.put("status", Inquiry.Status.NEW.name());
        p.put("heardFrom", heardFrom == null ? null : heardFrom.name());
        p.put("utmSource", a.utmSource());
        p.put("utmMedium", a.utmMedium());
        p.put("utmCampaign", a.utmCampaign());
        p.put("utmContent", a.utmContent());
        p.put("landingPath", a.landingPath());
        p.put("referrer", a.referrer());
        return jdbc.sql("""
                        INSERT INTO inquiry (car_id, name, phone, email, message, status, created_at, heard_from,
                                             utm_source, utm_medium, utm_campaign, utm_content, landing_path, referrer,
                                             car_kind, car_make, car_model, car_year, car_fuel, car_engine_cc,
                                             car_engine, car_power_hp)
                        VALUES (:carId, :name, :phone, :email, :message, :status, now(), :heardFrom,
                                :utmSource, :utmMedium, :utmCampaign, :utmContent, :landingPath, :referrer,
                                :kind, :make, :model, :year, :fuel, :engineCc, :engine, :powerHp)
                        RETURNING id""")
                .params(p)
                .query(Long.class)
                .single();
    }

    private static void putFacts(Map<String, Object> p, InquiryCarFacts f) {
        p.put("kind", f.kind().name());
        p.put("make", f.make());
        p.put("model", f.model());
        p.put("year", f.year());
        p.put("fuel", f.fuel() == null ? null : f.fuel().name());
        p.put("engineCc", f.engineCc());
        p.put("engine", f.engine());
        p.put("powerHp", f.powerHp());
    }

    /** The catalog's makes (any status), to read a make out of the general form's text. */
    public List<String> knownMakes() {
        return jdbc.sql("SELECT DISTINCT make FROM car WHERE make IS NOT NULL AND make <> ''")
                .query(String.class)
                .list();
    }

    /** An inquiry not filled yet ({@code car_kind} null, 053): its id and message. */
    public record Unfilled(long id, String message) {
    }

    public List<Unfilled> unfilled(long afterId, int limit) {
        return jdbc.sql("SELECT id, message FROM inquiry WHERE car_kind IS NULL AND id > :after ORDER BY id LIMIT :limit")
                .param("after", afterId)
                .param("limit", limit)
                .query((rs, n) -> new Unfilled(rs.getLong("id"), rs.getString("message")))
                .list();
    }

    /** Fills an inquiry's facts unless they were filled meanwhile. */
    public boolean fillFacts(long id, InquiryCarFacts facts) {
        Map<String, Object> p = new HashMap<>();
        putFacts(p, facts);
        p.put("id", id);
        return jdbc.sql("""
                        UPDATE inquiry SET car_kind = :kind, car_make = :make, car_model = :model, car_year = :year,
                               car_fuel = :fuel, car_engine_cc = :engineCc, car_engine = :engine,
                               car_power_hp = :powerHp
                        WHERE id = :id AND car_kind IS NULL""")
                .params(p)
                .update() == 1;
    }

    public Optional<Inquiry> findById(long id) {
        return jdbc.sql(SELECT + "WHERE i.id = :id")
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    /** Newest first; {@code status == null} means all statuses. */
    public List<Inquiry> list(Inquiry.Status status, int limit, int offset) {
        Map<String, Object> p = new HashMap<>();
        p.put("limit", limit);
        p.put("offset", offset);
        String where = "";
        if (status != null) {
            where = "WHERE i.status = :status ";
            p.put("status", status.name());
        }
        return jdbc.sql(SELECT + where + "ORDER BY i.created_at DESC, i.id DESC LIMIT :limit OFFSET :offset")
                .params(p)
                .query(MAPPER)
                .list();
    }

    public long count(Inquiry.Status status) {
        if (status == null) {
            return jdbc.sql("SELECT count(*) FROM inquiry").query(Long.class).single();
        }
        return jdbc.sql("SELECT count(*) FROM inquiry WHERE status = :status")
                .param("status", status.name())
                .query(Long.class)
                .single();
    }

    /** Returns false when the inquiry does not exist. */
    public boolean updateStatus(long id, Inquiry.Status status) {
        return jdbc.sql("UPDATE inquiry SET status = :status WHERE id = :id")
                .param("status", status.name())
                .param("id", id)
                .update() == 1;
    }

    /** Other inquiries from this phone (by its last 9 digits, see {@code OrderRepository.phoneKey}), newest first. */
    public List<Long> findIdsByPhoneKey(String phoneKey, long exceptId, int limit) {
        if (phoneKey == null) {
            return List.of();
        }
        return jdbc.sql("SELECT id FROM inquiry WHERE right(regexp_replace(phone, '\\D', '', 'g'), 9) = :key "
                        + "AND id <> :except ORDER BY id DESC LIMIT :limit")
                .param("key", phoneKey)
                .param("except", exceptId)
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    // --- the report (fixed column names only: nothing from the request goes into the SQL text) ---

    public List<Funnel> funnelByUtmSource(LocalDate from, LocalDate to) {
        return funnelBy("lower(i.utm_source)", from, to);
    }

    public List<Funnel> funnelByUtmCampaign(LocalDate from, LocalDate to) {
        return funnelBy("i.utm_campaign", from, to);
    }

    public List<Funnel> funnelByHeardFrom(LocalDate from, LocalDate to) {
        return funnelBy("i.heard_from", from, to);
    }

    /** The period's inquiries per key and how far their orders got (the order made from each inquiry). */
    private List<Funnel> funnelBy(String column, LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT " + column + " AS k, count(*) AS n, count(o.id) AS orders, "
                        + "count(*) FILTER (WHERE o.status IN ('CONTRACT_SIGNED', 'PAID', 'SHIPPED', 'ARRIVED', "
                        + "'DELIVERED')) AS agreed, "
                        + "count(*) FILTER (WHERE o.status = 'DELIVERED') AS delivered, "
                        + "count(*) FILTER (WHERE o.status = 'CANCELLED') AS lost "
                        + "FROM inquiry i LEFT JOIN customer_order o ON o.inquiry_id = i.id " + PERIOD
                        + "GROUP BY 1 ORDER BY n DESC, k NULLS LAST")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new Funnel(rs.getString("k"), rs.getLong("n"), rs.getLong("orders"),
                        rs.getLong("agreed"), rs.getLong("delivered"), rs.getLong("lost")))
                .list();
    }

    /** Why the period's inquiries did not buy (their cancelled orders' reasons; null = not given). */
    public List<Count> countLostReasons(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT o.lost_reason AS k, count(*) AS n FROM inquiry i "
                        + "JOIN customer_order o ON o.inquiry_id = i.id " + PERIOD
                        + "AND o.status = 'CANCELLED' GROUP BY 1 ORDER BY n DESC, k NULLS LAST")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new Count(rs.getString("k"), rs.getLong("n")))
                .list();
    }

    public long countBetween(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT count(*) FROM inquiry i " + PERIOD)
                .param("from", from)
                .param("to", to)
                .query(Long.class)
                .single();
    }

    public List<Count> countByStatus(LocalDate from, LocalDate to) {
        return countBy("i.status", from, to);
    }

    public List<Count> countByHeardFrom(LocalDate from, LocalDate to) {
        return countBy("i.heard_from", from, to);
    }

    public List<Count> countByUtmSource(LocalDate from, LocalDate to) {
        return countBy("lower(i.utm_source)", from, to);
    }

    public List<Count> countByUtmCampaign(LocalDate from, LocalDate to) {
        return countBy("i.utm_campaign", from, to);
    }

    private List<Count> countBy(String column, LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT " + column + " AS k, count(*) AS n FROM inquiry i " + PERIOD
                        + "GROUP BY 1 ORDER BY n DESC, k NULLS LAST")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new Count(rs.getString("k"), rs.getLong("n")))
                .list();
    }

    /** Per car, most first ({@code carId == null}: "find me a car" or a deleted car). */
    public List<CarCount> countByCar(LocalDate from, LocalDate to, int limit) {
        return jdbc.sql("""
                        SELECT i.car_id, c.title, c.slug, count(*) AS n
                        FROM inquiry i
                        LEFT JOIN car c ON c.id = i.car_id
                        """ + PERIOD + """
                        GROUP BY i.car_id, c.title, c.slug
                        ORDER BY n DESC, c.title NULLS LAST
                        LIMIT :limit""")
                .param("from", from)
                .param("to", to)
                .param("limit", limit)
                .query((rs, n) -> new CarCount(rs.getObject("car_id", Long.class), rs.getString("title"),
                        rs.getString("slug"), rs.getLong("n")))
                .list();
    }

    // --- what the inquiries asked about (053) ---

    private static final String FACT_COUNTS = "count(*) FILTER (WHERE i.car_kind = 'CAR') AS cars, "
            + "count(*) FILTER (WHERE i.car_kind = 'SEARCH') AS searches ";
    /** Output aliases cannot be used inside an ORDER BY expression, so the sum is counted again. */
    private static final String FACT_ORDER =
            "ORDER BY count(*) FILTER (WHERE i.car_kind IN ('CAR', 'SEARCH')) DESC, ";

    /** Per make (one row per make whatever its case, named by its most frequent spelling; null = not known). */
    public List<CarFactCount> countByCarMake(LocalDate from, LocalDate to, int limit) {
        return jdbc.sql("SELECT mode() WITHIN GROUP (ORDER BY i.car_make) AS make, " + FACT_COUNTS
                        + "FROM inquiry i " + PERIOD + "GROUP BY lower(i.car_make) " + FACT_ORDER
                        + "make NULLS LAST LIMIT :limit")
                .param("from", from)
                .param("to", to)
                .param("limit", limit)
                .query((rs, n) -> new CarFactCount(rs.getString("make"), null, null, rs.getLong("cars"),
                        rs.getLong("searches")))
                .list();
    }

    /** Per make and model (the inquiries with a model). */
    public List<CarFactCount> countByCarModel(LocalDate from, LocalDate to, int limit) {
        return jdbc.sql("SELECT mode() WITHIN GROUP (ORDER BY i.car_make) AS make, "
                        + "mode() WITHIN GROUP (ORDER BY i.car_model) AS model, " + FACT_COUNTS
                        + "FROM inquiry i " + PERIOD + "AND i.car_model IS NOT NULL "
                        + "GROUP BY lower(i.car_make), lower(i.car_model) " + FACT_ORDER
                        + "make NULLS LAST, model LIMIT :limit")
                .param("from", from)
                .param("to", to)
                .param("limit", limit)
                .query((rs, n) -> new CarFactCount(rs.getString("make"), rs.getString("model"), null,
                        rs.getLong("cars"), rs.getLong("searches")))
                .list();
    }

    /** Per year (a car's year; the general form's "from" year), newest first; null = not known. */
    public List<CarFactCount> countByCarYear(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT i.car_year::text AS k, " + FACT_COUNTS + "FROM inquiry i " + PERIOD
                        + "GROUP BY i.car_year ORDER BY i.car_year DESC NULLS LAST")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new CarFactCount(null, null, rs.getString("k"), rs.getLong("cars"),
                        rs.getLong("searches")))
                .list();
    }

    /** Per fuel ({@code FuelType} name; null = not known: the general form has none). */
    public List<CarFactCount> countByCarFuel(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT i.car_fuel AS k, " + FACT_COUNTS + "FROM inquiry i " + PERIOD
                        + "GROUP BY i.car_fuel " + FACT_ORDER + "k NULLS LAST")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new CarFactCount(null, null, rs.getString("k"), rs.getLong("cars"),
                        rs.getLong("searches")))
                .list();
    }

    /** The inquiries about a car per fuel and engine size (cc rounded to 100; null = none, e.g. electric). */
    public List<EngineCount> countByCarEngine(LocalDate from, LocalDate to, int limit) {
        return jdbc.sql("SELECT i.car_fuel AS fuel, (round(i.car_engine_cc / 100.0) * 100)::int AS cc, "
                        + "count(*) AS n FROM inquiry i " + PERIOD + "AND i.car_kind = 'CAR' "
                        + "GROUP BY 1, 2 ORDER BY n DESC, fuel NULLS LAST, cc NULLS LAST LIMIT :limit")
                .param("from", from)
                .param("to", to)
                .param("limit", limit)
                .query((rs, n) -> new EngineCount(rs.getString("fuel"), rs.getObject("cc", Integer.class),
                        rs.getLong("n")))
                .list();
    }

    /** One inquiry with what it asked about, for the CSV download. */
    public record FactsRow(long id, OffsetDateTime createdAt, String kind, Long carId, String make, String model,
                           Integer year, String fuel, Integer engineCc, String engine, Integer powerHp, String status,
                           String heardFrom, String utmSource, String utmCampaign) {
    }

    /** The period's inquiries, oldest first. */
    public List<FactsRow> factsRows(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT i.id, i.created_at, i.car_kind, i.car_id, i.car_make, i.car_model, i.car_year,
                               i.car_fuel, i.car_engine_cc, i.car_engine, i.car_power_hp, i.status, i.heard_from,
                               i.utm_source, i.utm_campaign
                        FROM inquiry i
                        """ + PERIOD + "ORDER BY i.created_at, i.id")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new FactsRow(rs.getLong("id"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("car_kind"), rs.getObject("car_id", Long.class), rs.getString("car_make"),
                        rs.getString("car_model"), rs.getObject("car_year", Integer.class), rs.getString("car_fuel"),
                        rs.getObject("car_engine_cc", Integer.class), rs.getString("car_engine"),
                        rs.getObject("car_power_hp", Integer.class), rs.getString("status"),
                        rs.getString("heard_from"), rs.getString("utm_source"), rs.getString("utm_campaign")))
                .list();
    }

    /** Per week (Monday, Sofia time), oldest first; weeks without inquiries are left out. */
    public List<WeekCount> countByWeek(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT date_trunc('week', " + LOCAL_DAY + ")::date AS w, count(*) AS n FROM inquiry i "
                        + PERIOD + "GROUP BY 1 ORDER BY 1")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new WeekCount(rs.getObject("w", LocalDate.class), rs.getLong("n")))
                .list();
    }
}
