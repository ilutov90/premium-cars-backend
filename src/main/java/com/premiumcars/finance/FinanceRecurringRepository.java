package com.premiumcars.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL for the {@code finance_recurring} table. */
@Repository
public class FinanceRecurringRepository {

    /** A repeating item as stored, with its category's name and the last date it made an entry for. */
    record RecurringRow(long id, FinanceKind kind, long categoryId, String categoryName, BigDecimal amountEur,
                        String description, RecurringFrequency frequency, int dayOfMonth, Integer month,
                        LocalDate startDate, LocalDate endDate, boolean active, LocalDate lastDate,
                        String createdBy) {

        RecurringSchedule schedule() {
            return new RecurringSchedule(frequency, dayOfMonth, month, startDate, endDate);
        }
    }

    /** The fields a repeating item is saved with. */
    record RecurringFields(FinanceKind kind, long categoryId, BigDecimal amountEur, String description,
                           RecurringFrequency frequency, int dayOfMonth, Integer month, LocalDate startDate,
                           LocalDate endDate, boolean active) {
    }

    private static final String SELECT = """
            SELECT r.id, r.kind, r.category_id, c.name AS category_name, r.amount_eur, r.description, r.frequency,
                   r.day_of_month, r.month, r.start_date, r.end_date, r.active, r.last_date, r.created_by
            FROM finance_recurring r
            JOIN finance_category c ON c.id = r.category_id
            """;

    private static final RowMapper<RecurringRow> MAPPER = (rs, n) -> new RecurringRow(rs.getLong("id"),
            FinanceKind.valueOf(rs.getString("kind")), rs.getLong("category_id"), rs.getString("category_name"),
            rs.getBigDecimal("amount_eur"), rs.getString("description"),
            RecurringFrequency.valueOf(rs.getString("frequency")), rs.getInt("day_of_month"),
            rs.getObject("month", Integer.class), rs.getObject("start_date", LocalDate.class),
            rs.getObject("end_date", LocalDate.class), rs.getBoolean("active"),
            rs.getObject("last_date", LocalDate.class), rs.getString("created_by"));

    private final JdbcClient jdbc;

    public FinanceRecurringRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Active ones first, then by id. */
    public List<RecurringRow> findAll() {
        return jdbc.sql(SELECT + "ORDER BY r.active DESC, r.id").query(MAPPER).list();
    }

    /** The active ones that may have an entry due by {@code today}. */
    public List<RecurringRow> findActiveStartedBy(LocalDate today) {
        return jdbc.sql(SELECT + "WHERE r.active AND r.start_date <= :today ORDER BY r.id")
                .param("today", today)
                .query(MAPPER)
                .list();
    }

    public Optional<RecurringRow> findById(long id) {
        return jdbc.sql(SELECT + "WHERE r.id = :id").param("id", id).query(MAPPER).optional();
    }

    public long insert(RecurringFields f, String admin) {
        Map<String, Object> p = params(f);
        p.put("admin", admin);
        return jdbc.sql("""
                        INSERT INTO finance_recurring (kind, category_id, amount_eur, description, frequency,
                                                       day_of_month, month, start_date, end_date, active, created_by)
                        VALUES (:kind, :categoryId, :amount, :description, :frequency, :dayOfMonth, :month,
                                :startDate, :endDate, :active, :admin)
                        RETURNING id""")
                .params(p)
                .query(Long.class)
                .single();
    }

    public void update(long id, RecurringFields f) {
        Map<String, Object> p = params(f);
        p.put("id", id);
        jdbc.sql("""
                        UPDATE finance_recurring SET kind = :kind, category_id = :categoryId, amount_eur = :amount,
                               description = :description, frequency = :frequency, day_of_month = :dayOfMonth,
                               month = :month, start_date = :startDate, end_date = :endDate, active = :active,
                               updated_at = now()
                        WHERE id = :id""")
                .params(p)
                .update();
    }

    /** Notes the last date an entry was made for (never moved back). */
    public void markMade(long id, LocalDate date) {
        jdbc.sql("UPDATE finance_recurring SET last_date = GREATEST(coalesce(last_date, :date), :date) WHERE id = :id")
                .param("id", id)
                .param("date", date)
                .update();
    }

    /** Its entries stay (their recurring_id becomes null). */
    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM finance_recurring WHERE id = :id").param("id", id).update() == 1;
    }

    private static Map<String, Object> params(RecurringFields f) {
        Map<String, Object> p = new HashMap<>();
        p.put("kind", f.kind().name());
        p.put("categoryId", f.categoryId());
        p.put("amount", f.amountEur());
        p.put("description", f.description());
        p.put("frequency", f.frequency().name());
        p.put("dayOfMonth", f.dayOfMonth());
        p.put("month", f.month());
        p.put("startDate", f.startDate());
        p.put("endDate", f.endDate());
        p.put("active", f.active());
        return p;
    }
}
