package com.premiumcars.finance;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.finance.FinanceDtos.Category;

/** All SQL for the {@code finance_category} table. */
@Repository
public class FinanceCategoryRepository {

    /** {@code system_key} of the cars' profit category ("Печалба от кола"). */
    static final String CAR_PROFIT = "CAR_PROFIT";

    private static final String SELECT = """
            SELECT c.id, c.kind, c.name, c.channel, c.sort_order, c.archived, c.system_key,
                   (EXISTS (SELECT 1 FROM finance_entry e WHERE e.category_id = c.id)
                    OR EXISTS (SELECT 1 FROM finance_recurring r WHERE r.category_id = c.id)) AS used
            FROM finance_category c
            """;

    /** A category with its system key (null for the admins' own). */
    record CategoryRow(Category category, String systemKey) {
    }

    private static final RowMapper<CategoryRow> MAPPER = (rs, n) -> {
        String channel = rs.getString("channel");
        return new CategoryRow(new Category(rs.getLong("id"), FinanceKind.valueOf(rs.getString("kind")),
                rs.getString("name"), channel == null ? null : AdChannel.valueOf(channel), rs.getInt("sort_order"),
                rs.getBoolean("archived"), rs.getBoolean("used")), rs.getString("system_key"));
    };

    private final JdbcClient jdbc;

    public FinanceCategoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** By kind (income first), sort order, name; archived ones included. */
    public List<CategoryRow> findAll() {
        return jdbc.sql(SELECT
                        + "ORDER BY CASE c.kind WHEN 'INCOME' THEN 0 ELSE 1 END, c.sort_order, lower(c.name), c.id")
                .query(MAPPER)
                .list();
    }

    public Optional<CategoryRow> findById(long id) {
        return jdbc.sql(SELECT + "WHERE c.id = :id").param("id", id).query(MAPPER).optional();
    }

    /** The id of the cars' profit category; empty only if it was removed from the database by hand. */
    public Optional<Long> carProfitId() {
        return jdbc.sql("SELECT id FROM finance_category WHERE system_key = :key")
                .param("key", CAR_PROFIT)
                .query(Long.class)
                .optional();
    }

    /** Another category of this kind has this name (case aside). */
    public boolean nameTaken(FinanceKind kind, String name, Long exceptId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM finance_category WHERE kind = :kind "
                        + "AND lower(name) = lower(:name) AND id <> :except)")
                .param("kind", kind.name())
                .param("name", name)
                .param("except", exceptId == null ? -1L : exceptId)
                .query(Boolean.class)
                .single();
    }

    public long insert(FinanceKind kind, String name, AdChannel channel, int sortOrder, boolean archived) {
        return jdbc.sql("""
                        INSERT INTO finance_category (kind, name, channel, sort_order, archived)
                        VALUES (:kind, :name, :channel, :sortOrder, :archived)
                        RETURNING id""")
                .params(params(kind, name, channel, sortOrder, archived))
                .query(Long.class)
                .single();
    }

    public void update(long id, FinanceKind kind, String name, AdChannel channel, int sortOrder, boolean archived) {
        Map<String, Object> p = params(kind, name, channel, sortOrder, archived);
        p.put("id", id);
        jdbc.sql("""
                        UPDATE finance_category SET kind = :kind, name = :name, channel = :channel,
                               sort_order = :sortOrder, archived = :archived
                        WHERE id = :id""")
                .params(p)
                .update();
    }

    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM finance_category WHERE id = :id").param("id", id).update() == 1;
    }

    private static Map<String, Object> params(FinanceKind kind, String name, AdChannel channel, int sortOrder,
                                              boolean archived) {
        Map<String, Object> p = new HashMap<>();
        p.put("kind", kind.name());
        p.put("name", name);
        p.put("channel", channel == null ? null : channel.name());
        p.put("sortOrder", sortOrder);
        p.put("archived", archived);
        return p;
    }
}
