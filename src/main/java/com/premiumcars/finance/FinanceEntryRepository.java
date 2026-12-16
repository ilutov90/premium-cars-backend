package com.premiumcars.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.finance.FinanceDtos.CategoryTotal;
import com.premiumcars.finance.FinanceDtos.Entry;
import com.premiumcars.finance.FinanceDtos.Totals;
import com.premiumcars.order.OrderStatus;

/** All SQL for the {@code finance_entry} table, with the summaries over it. */
@Repository
public class FinanceEntryRepository {

    private static final String SELECT = """
            SELECT e.id, e.kind, e.category_id, c.name AS category_name, e.entry_date, e.amount_eur,
                   e.original_amount, e.original_currency, e.description, e.order_id, o.car_title AS order_title,
                   e.recurring_id, e.created_by, e.created_at
            FROM finance_entry e
            JOIN finance_category c ON c.id = e.category_id
            LEFT JOIN customer_order o ON o.id = e.order_id
            """;

    private static final RowMapper<Entry> MAPPER = (rs, n) -> {
        OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
        return new Entry(rs.getLong("id"), FinanceKind.valueOf(rs.getString("kind")), rs.getLong("category_id"),
                rs.getString("category_name"), rs.getObject("entry_date", LocalDate.class),
                rs.getBigDecimal("amount_eur"), rs.getBigDecimal("original_amount"),
                rs.getString("original_currency"), rs.getString("description"), rs.getObject("order_id", Long.class),
                rs.getString("order_title"), rs.getObject("recurring_id", Long.class), List.of(),
                rs.getString("created_by"), created == null ? null : created.toInstant());
    };

    /** What the entry list is filtered by; every field optional. */
    record Filter(LocalDate from, LocalDate to, FinanceKind kind, Long categoryId, String q) {
    }

    /** The fields an entry is saved with. */
    record EntryFields(FinanceKind kind, long categoryId, LocalDate date, BigDecimal amountEur,
                       BigDecimal originalAmount, String originalCurrency, String description, Long orderId) {
    }

    /** An order with what its car's profit is made of (see {@link OrderProfits}). */
    record OrderProfitRow(long orderId, String orderTitle, String customerName, OrderStatus status,
                          LocalDate contractDate, BigDecimal agreedPriceEur, BigDecimal sitePriceEur,
                          BigDecimal markupEur, Long entryId, BigDecimal entryAmountEur) {
    }

    private final JdbcClient jdbc;

    public FinanceEntryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- entries

    /** Newest date first, then the newest entry. */
    public List<Entry> find(Filter f, int limit, int offset) {
        Map<String, Object> p = new HashMap<>();
        String where = where(f, p);
        p.put("limit", limit);
        p.put("offset", offset);
        return jdbc.sql(SELECT + where + "ORDER BY e.entry_date DESC, e.id DESC LIMIT :limit OFFSET :offset")
                .params(p)
                .query(MAPPER)
                .list();
    }

    /** Oldest first, for the CSV. */
    public List<Entry> findAllOldestFirst(Filter f) {
        Map<String, Object> p = new HashMap<>();
        return jdbc.sql(SELECT + where(f, p) + "ORDER BY e.entry_date, e.id")
                .params(p)
                .query(MAPPER)
                .list();
    }

    public long count(Filter f) {
        Map<String, Object> p = new HashMap<>();
        return jdbc.sql("SELECT count(*) FROM finance_entry e LEFT JOIN customer_order o ON o.id = e.order_id "
                        + where(f, p))
                .params(p)
                .query(Long.class)
                .single();
    }

    /** Income and expenses of every entry the filter matches. */
    public Totals totals(Filter f) {
        Map<String, Object> p = new HashMap<>();
        return jdbc.sql("SELECT " + SUMS + " FROM finance_entry e LEFT JOIN customer_order o ON o.id = e.order_id "
                        + where(f, p))
                .params(p)
                .query((rs, n) -> Totals.of(rs.getBigDecimal("income"), rs.getBigDecimal("expense")))
                .single();
    }

    private static final String SUMS = "coalesce(sum(e.amount_eur) FILTER (WHERE e.kind = 'INCOME'), 0) AS income, "
            + "coalesce(sum(e.amount_eur) FILTER (WHERE e.kind = 'EXPENSE'), 0) AS expense";

    /** Fixed fragments with named parameters only; {@code q} is matched as plain text (no LIKE patterns). */
    private static String where(Filter f, Map<String, Object> p) {
        List<String> parts = new ArrayList<>();
        if (f.from() != null) {
            parts.add("e.entry_date >= :from");
            p.put("from", f.from());
        }
        if (f.to() != null) {
            parts.add("e.entry_date <= :to");
            p.put("to", f.to());
        }
        if (f.kind() != null) {
            parts.add("e.kind = :kind");
            p.put("kind", f.kind().name());
        }
        if (f.categoryId() != null) {
            parts.add("e.category_id = :categoryId");
            p.put("categoryId", f.categoryId());
        }
        if (f.q() != null) {
            parts.add("(strpos(lower(coalesce(e.description, '')), lower(:q)) > 0 "
                    + "OR strpos(lower(coalesce(o.car_title, '')), lower(:q)) > 0 "
                    + "OR strpos(lower(coalesce(o.customer_name, '')), lower(:q)) > 0)");
            p.put("q", f.q());
        }
        return parts.isEmpty() ? "" : "WHERE " + String.join(" AND ", parts) + " ";
    }

    public Optional<Entry> findById(long id) {
        return jdbc.sql(SELECT + "WHERE e.id = :id").param("id", id).query(MAPPER).optional();
    }

    /** The entry made for this order, if any. */
    public Optional<Long> findIdByOrder(long orderId) {
        return jdbc.sql("SELECT id FROM finance_entry WHERE order_id = :orderId")
                .param("orderId", orderId)
                .query(Long.class)
                .optional();
    }

    public long insert(EntryFields f, String admin) {
        Map<String, Object> p = params(f);
        p.put("admin", admin);
        return jdbc.sql("""
                        INSERT INTO finance_entry (kind, category_id, entry_date, amount_eur, original_amount,
                                                   original_currency, description, order_id, created_by)
                        VALUES (:kind, :categoryId, :date, :amount, :originalAmount, :originalCurrency,
                                :description, :orderId, :admin)
                        RETURNING id""")
                .params(p)
                .query(Long.class)
                .single();
    }

    public void update(long id, EntryFields f) {
        Map<String, Object> p = params(f);
        p.put("id", id);
        jdbc.sql("""
                        UPDATE finance_entry SET kind = :kind, category_id = :categoryId, entry_date = :date,
                               amount_eur = :amount, original_amount = :originalAmount,
                               original_currency = :originalCurrency, description = :description,
                               order_id = :orderId, updated_at = now()
                        WHERE id = :id""")
                .params(p)
                .update();
    }

    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM finance_entry WHERE id = :id").param("id", id).update() == 1;
    }

    /**
     * A repeating item's entry for one date; nothing when it already has one for that date.
     *
     * @return true when the entry was made
     */
    public boolean insertRecurring(long recurringId, FinanceKind kind, long categoryId, LocalDate date,
                                   BigDecimal amount, String description, String createdBy) {
        Map<String, Object> p = new HashMap<>();
        p.put("recurringId", recurringId);
        p.put("kind", kind.name());
        p.put("categoryId", categoryId);
        p.put("date", date);
        p.put("amount", amount);
        p.put("description", description);
        p.put("admin", createdBy);
        return jdbc.sql("""
                        INSERT INTO finance_entry (kind, category_id, entry_date, amount_eur, description,
                                                   recurring_id, created_by)
                        VALUES (:kind, :categoryId, :date, :amount, :description, :recurringId, :admin)
                        ON CONFLICT (recurring_id, entry_date) WHERE recurring_id IS NOT NULL DO NOTHING""")
                .params(p)
                .update() == 1;
    }

    private static Map<String, Object> params(EntryFields f) {
        Map<String, Object> p = new HashMap<>();
        p.put("kind", f.kind().name());
        p.put("categoryId", f.categoryId());
        p.put("date", f.date());
        p.put("amount", f.amountEur());
        p.put("originalAmount", f.originalAmount());
        p.put("originalCurrency", f.originalCurrency());
        p.put("description", f.description());
        p.put("orderId", f.orderId());
        return p;
    }

    // ---------------------------------------------------------------- summary

    /** Income and expenses of the entries dated in [from, to]; both null = every entry. */
    public Totals totalsBetween(LocalDate from, LocalDate to) {
        return totals(new Filter(from, to, null, null, null));
    }

    /** The period per category, biggest first. */
    public List<CategoryTotal> byCategory(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT c.id, c.name, c.kind, sum(e.amount_eur) AS amount
                        FROM finance_entry e
                        JOIN finance_category c ON c.id = e.category_id
                        WHERE e.entry_date BETWEEN :from AND :to
                        GROUP BY c.id, c.name, c.kind
                        ORDER BY amount DESC, c.name""")
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new CategoryTotal(rs.getLong("id"), rs.getString("name"),
                        FinanceKind.valueOf(rs.getString("kind")), FinanceDtos.money(rs.getBigDecimal("amount"))))
                .list();
    }

    /** The period per month that has entries: "yyyy-MM" -> totals. */
    public Map<String, Totals> byMonth(LocalDate from, LocalDate to) {
        Map<String, Totals> months = new HashMap<>();
        jdbc.sql("SELECT to_char(e.entry_date, 'YYYY-MM') AS month, " + SUMS + " FROM finance_entry e "
                        + "WHERE e.entry_date BETWEEN :from AND :to GROUP BY 1")
                .param("from", from)
                .param("to", to)
                .query(rs -> {
                    months.put(rs.getString("month"),
                            Totals.of(rs.getBigDecimal("income"), rs.getBigDecimal("expense")));
                });
        return months;
    }

    /** The period's expenses per ad channel of their category. */
    public Map<AdChannel, BigDecimal> spendByChannel(LocalDate from, LocalDate to) {
        Map<AdChannel, BigDecimal> spend = new HashMap<>();
        jdbc.sql("""
                        SELECT c.channel, sum(e.amount_eur) AS amount
                        FROM finance_entry e
                        JOIN finance_category c ON c.id = e.category_id
                        WHERE e.kind = 'EXPENSE' AND c.channel IS NOT NULL AND e.entry_date BETWEEN :from AND :to
                        GROUP BY c.channel""")
                .param("from", from)
                .param("to", to)
                .query(rs -> {
                    spend.put(AdChannel.valueOf(rs.getString("channel")),
                            FinanceDtos.money(rs.getBigDecimal("amount")));
                });
        return spend;
    }

    // ---------------------------------------------------------------- the orders' car profit

    private static final String ORDER_PROFITS = """
            SELECT o.id, o.car_title, o.customer_name, o.status, o.contract_date, o.agreed_price_eur,
                   o.car_price_eur, (c.price_breakdown ->> 'profitEur')::numeric AS markup,
                   e.id AS entry_id, e.amount_eur AS entry_amount
            FROM customer_order o
            LEFT JOIN car c ON c.id = o.car_id
            LEFT JOIN finance_entry e ON e.order_id = o.id
            """;

    private static final RowMapper<OrderProfitRow> PROFIT_MAPPER = (rs, n) -> new OrderProfitRow(rs.getLong("id"),
            rs.getString("car_title"), rs.getString("customer_name"), OrderStatus.valueOf(rs.getString("status")),
            rs.getObject("contract_date", LocalDate.class), rs.getBigDecimal("agreed_price_eur"),
            rs.getBigDecimal("car_price_eur"), rs.getBigDecimal("markup"), rs.getObject("entry_id", Long.class),
            rs.getBigDecimal("entry_amount"));

    /** The agreed orders (not potential, not cancelled), the newest contract first; {@code missing}: without entry. */
    public List<OrderProfitRow> orderProfits(boolean missing) {
        return jdbc.sql(ORDER_PROFITS + "WHERE o.status NOT IN ('LEAD', 'CANCELLED') "
                        + (missing ? "AND e.id IS NULL " : "")
                        + "ORDER BY o.contract_date DESC NULLS LAST, o.id DESC")
                .query(PROFIT_MAPPER)
                .list();
    }

    /** Any order, whatever its status. */
    public Optional<OrderProfitRow> orderProfit(long orderId) {
        return jdbc.sql(ORDER_PROFITS + "WHERE o.id = :id").param("id", orderId).query(PROFIT_MAPPER).optional();
    }

    public boolean orderExists(long orderId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM customer_order WHERE id = :id)")
                .param("id", orderId)
                .query(Boolean.class)
                .single();
    }
}
