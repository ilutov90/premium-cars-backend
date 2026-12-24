package com.premiumcars.catalog.repo;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarStatus;

/** All SQL for {@code car_photo_gap}: the cars that have fewer photos than their listing. */
@Repository
public class CarPhotoGapRepository {

    /** Asked this many times without getting all photos: shown as stuck (still asked again). */
    public static final int STUCK_AFTER = 3;

    /** A car whose photos are to be asked again. */
    public record Due(long carId, String sourceUrl, int attempts) {
    }

    /** @param completed in the last 7 days */
    public record Counts(int waiting, int stuck, int completed) {
    }

    /**
     * A car still without all photos, for the admin panel.
     *
     * @param photos how many it has now
     * @param total  how many its listing has; null when not known yet
     */
    public record Gap(long carId, String slug, String title, CarStatus status, int photos, Integer total, int attempts,
                      String lastError, Instant notedAt, Instant lastTryAt) {
    }

    private final JdbcClient jdbc;

    public CarPhotoGapRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void note(long carId, Integer total) {
        jdbc.sql("""
                        INSERT INTO car_photo_gap (car_id, photos_total) VALUES (:carId, :total)
                        ON CONFLICT (car_id) DO UPDATE SET photos_total = EXCLUDED.photos_total, attempts = 0,
                            last_error = NULL, noted_at = now(), next_try_at = now(), done_at = NULL""")
                .param("carId", carId)
                .param("total", total, Types.INTEGER)
                .update();
    }

    /** The source's cars whose turn it is, those waiting the longest first. */
    public List<Due> due(CarSource source, int limit) {
        return jdbc.sql("""
                        SELECT g.car_id, c.source_url, g.attempts FROM car_photo_gap g JOIN car c ON c.id = g.car_id
                         WHERE c.source = :source AND c.source_url IS NOT NULL AND g.done_at IS NULL
                           AND g.next_try_at <= now()
                         ORDER BY g.next_try_at, g.car_id LIMIT :limit""")
                .param("source", source.name())
                .param("limit", limit)
                .query((rs, n) -> new Due(rs.getLong("car_id"), rs.getString("source_url"), rs.getInt("attempts")))
                .list();
    }

    /** The car has all photos it can take now. */
    public void completed(long carId, int total) {
        jdbc.sql("""
                        UPDATE car_photo_gap SET photos_total = :total, last_error = NULL, last_try_at = now(),
                            done_at = now() WHERE car_id = :carId""")
                .param("total", total)
                .param("carId", carId)
                .update();
    }

    /** Nothing was missing. */
    public void remove(long carId) {
        jdbc.sql("DELETE FROM car_photo_gap WHERE car_id = :carId").param("carId", carId).update();
    }

    /** @param total null = still not known */
    public void failed(long carId, Integer total, String error, Instant nextTry) {
        jdbc.sql("""
                        UPDATE car_photo_gap SET photos_total = COALESCE(:total, photos_total), attempts = attempts + 1,
                            last_error = :error, last_try_at = now(), next_try_at = :next WHERE car_id = :carId""")
                .param("total", total, Types.INTEGER)
                .param("error", error == null || error.length() <= 500 ? error : error.substring(0, 500),
                        Types.VARCHAR)
                .param("next", Timestamp.from(nextTry))
                .param("carId", carId)
                .update();
    }

    public Counts counts(CarSource source) {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE g.done_at IS NULL) AS waiting,
                               count(*) FILTER (WHERE g.done_at IS NULL AND g.attempts >= :stuck) AS stuck,
                               count(*) FILTER (WHERE g.done_at >= now() - INTERVAL '7 days') AS completed
                          FROM car_photo_gap g JOIN car c ON c.id = g.car_id WHERE c.source = :source""")
                .param("stuck", STUCK_AFTER)
                .param("source", source.name())
                .query((rs, n) -> new Counts(rs.getInt("waiting"), rs.getInt("stuck"), rs.getInt("completed")))
                .single();
    }

    /** The cars still incomplete, the newest first. */
    public List<Gap> page(CarSource source, long offset, int limit) {
        return jdbc.sql("""
                        SELECT g.car_id, c.slug, c.title, c.status, g.photos_total, g.attempts, g.last_error, g.noted_at,
                               g.last_try_at,
                               (SELECT count(*) FROM car_image i WHERE i.car_id = c.id) AS photos
                          FROM car_photo_gap g JOIN car c ON c.id = g.car_id
                         WHERE c.source = :source AND g.done_at IS NULL
                         ORDER BY g.noted_at DESC, g.car_id DESC LIMIT :limit OFFSET :offset""")
                .param("source", source.name())
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, n) -> gap(rs))
                .list();
    }

    private static Gap gap(ResultSet rs) throws SQLException {
        Timestamp lastTry = rs.getTimestamp("last_try_at");
        return new Gap(rs.getLong("car_id"), rs.getString("slug"), rs.getString("title"),
                CarStatus.valueOf(rs.getString("status")), rs.getInt("photos"), (Integer) rs.getObject("photos_total"),
                rs.getInt("attempts"), rs.getString("last_error"), rs.getTimestamp("noted_at").toInstant(),
                lastTry == null ? null : lastTry.toInstant());
    }
}
