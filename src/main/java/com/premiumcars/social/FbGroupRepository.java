package com.premiumcars.social;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.social.FbGroupDtos.FbGroup;
import com.premiumcars.social.FbGroupDtos.FbGroupShare;

/** All SQL for {@code fb_group} and {@code fb_group_share}. */
@Repository
public class FbGroupRepository {

    private static final RowMapper<FbGroup> GROUP = (rs, n) -> new FbGroup(rs.getLong("id"), rs.getString("name"),
            rs.getString("url"), rs.getString("note"), rs.getBoolean("active"), rs.getInt("sort_order"),
            rs.getInt("shares"));

    private static final RowMapper<FbGroupShare> SHARE = (rs, n) -> {
        Timestamp at = rs.getTimestamp("shared_at");
        return new FbGroupShare(rs.getLong("id"), rs.getString("name"), rs.getString("url"), rs.getString("note"),
                at == null ? null : at.toInstant(), rs.getString("shared_by"));
    };

    private static final String SELECT_GROUP = """
            SELECT g.id, g.name, g.url, g.note, g.active, g.sort_order,
                   (SELECT count(*) FROM fb_group_share s WHERE s.group_id = g.id) AS shares
            FROM fb_group g
            """;

    private final JdbcClient jdbc;

    public FbGroupRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<FbGroup> findAll() {
        return jdbc.sql(SELECT_GROUP + "ORDER BY g.sort_order, lower(g.name), g.id").query(GROUP).list();
    }

    public Optional<FbGroup> findById(long id) {
        return jdbc.sql(SELECT_GROUP + "WHERE g.id = :id").param("id", id).query(GROUP).optional();
    }

    /** The id of another group with this link, if any. */
    public Optional<Long> findIdByUrl(String url) {
        return jdbc.sql("SELECT id FROM fb_group WHERE url = :url").param("url", url).query(Long.class).optional();
    }

    public long insert(String name, String url, String note, boolean active, int sortOrder) {
        return jdbc.sql("""
                INSERT INTO fb_group (name, url, note, active, sort_order)
                VALUES (:name, :url, :note, :active, :sortOrder)
                RETURNING id
                """)
                .param("name", name).param("url", url).param("note", note)
                .param("active", active).param("sortOrder", sortOrder)
                .query(Long.class).single();
    }

    public boolean update(long id, String name, String url, String note, boolean active, int sortOrder) {
        return jdbc.sql("""
                UPDATE fb_group SET name = :name, url = :url, note = :note, active = :active,
                       sort_order = :sortOrder
                WHERE id = :id
                """)
                .param("id", id).param("name", name).param("url", url).param("note", note)
                .param("active", active).param("sortOrder", sortOrder)
                .update() > 0;
    }

    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM fb_group WHERE id = :id").param("id", id).update() > 0;
    }

    public boolean carExists(long carId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM car WHERE id = :id)").param("id", carId)
                .query(Boolean.class).single();
    }

    /** Every active group with this car's share, if any. */
    public List<FbGroupShare> sharesOfCar(long carId) {
        return jdbc.sql("""
                SELECT g.id, g.name, g.url, g.note, s.shared_at, s.shared_by
                FROM fb_group g
                LEFT JOIN fb_group_share s ON s.group_id = g.id AND s.car_id = :carId
                WHERE g.active
                ORDER BY g.sort_order, lower(g.name), g.id
                """).param("carId", carId).query(SHARE).list();
    }

    public Optional<FbGroupShare> shareOf(long carId, long groupId) {
        return jdbc.sql("""
                SELECT g.id, g.name, g.url, g.note, s.shared_at, s.shared_by
                FROM fb_group g
                LEFT JOIN fb_group_share s ON s.group_id = g.id AND s.car_id = :carId
                WHERE g.id = :groupId
                """).param("carId", carId).param("groupId", groupId).query(SHARE).optional();
    }

    /** Marks the car as shared now; an existing record keeps its first time. */
    public void markShared(long carId, long groupId, String by) {
        jdbc.sql("""
                INSERT INTO fb_group_share (car_id, group_id, shared_by) VALUES (:carId, :groupId, :by)
                ON CONFLICT (car_id, group_id) DO NOTHING
                """).param("carId", carId).param("groupId", groupId).param("by", by).update();
    }

    public void unmark(long carId, long groupId) {
        jdbc.sql("DELETE FROM fb_group_share WHERE car_id = :carId AND group_id = :groupId")
                .param("carId", carId).param("groupId", groupId).update();
    }
}
