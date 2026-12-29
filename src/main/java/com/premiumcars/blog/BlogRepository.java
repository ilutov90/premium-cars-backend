package com.premiumcars.blog;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL for the {@code blog_post} and {@code blog_image} tables. */
@Repository
public class BlogRepository {

    private static final String SELECT = """
            SELECT id, slug, title, excerpt, body, cover_path, seo_title, seo_description, published, published_at,
                   created_at, updated_at
            FROM blog_post
            """;

    private static final RowMapper<BlogPost> MAPPER = (rs, n) -> new BlogPost(
            rs.getLong("id"),
            rs.getString("slug"),
            rs.getString("title"),
            rs.getString("excerpt"),
            rs.getString("body"),
            rs.getString("cover_path"),
            rs.getString("seo_title"),
            rs.getString("seo_description"),
            rs.getBoolean("published"),
            instant(rs.getObject("published_at", OffsetDateTime.class)),
            instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("updated_at", OffsetDateTime.class)));

    private final JdbcClient jdbc;

    public BlogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }

    public long insert(Fields f) {
        return jdbc.sql("""
                        INSERT INTO blog_post (slug, title, excerpt, body, seo_title, seo_description, published,
                                               published_at)
                        VALUES (:slug, :title, :excerpt, :body, :seoTitle, :seoDescription, :published,
                                CASE WHEN :published THEN now() END)
                        RETURNING id""")
                .params(f.params())
                .query(Long.class)
                .single();
    }

    /** The first publishing sets the date, which stays when the article is hidden and shown again. */
    public boolean update(long id, Fields f) {
        Map<String, Object> p = f.params();
        p.put("id", id);
        return jdbc.sql("""
                        UPDATE blog_post
                        SET slug = :slug, title = :title, excerpt = :excerpt, body = :body, seo_title = :seoTitle,
                            seo_description = :seoDescription, published = :published,
                            published_at = CASE WHEN :published THEN COALESCE(published_at, now())
                                                ELSE published_at END,
                            updated_at = now()
                        WHERE id = :id""")
                .params(p)
                .update() == 1;
    }

    /** Sets (or clears, with null) the main photo; returns false when the article does not exist. */
    public boolean updateCover(long id, String coverPath) {
        Map<String, Object> p = new HashMap<>();
        p.put("id", id);
        p.put("coverPath", coverPath);
        return jdbc.sql("UPDATE blog_post SET cover_path = :coverPath, updated_at = now() WHERE id = :id")
                .params(p)
                .update() == 1;
    }

    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM blog_post WHERE id = :id").param("id", id).update() == 1;
    }

    public Optional<BlogPost> findById(long id) {
        return jdbc.sql(SELECT + "WHERE id = :id").param("id", id).query(MAPPER).optional();
    }

    public Optional<BlogPost> findPublished(String slug) {
        return jdbc.sql(SELECT + "WHERE slug = :slug AND published").param("slug", slug).query(MAPPER).optional();
    }

    /** All articles for the admin panel, the last changed first. */
    public List<BlogPost> findAll() {
        return jdbc.sql(SELECT + "ORDER BY updated_at DESC, id DESC").query(MAPPER).list();
    }

    public List<BlogPost> findPublished(int limit, long offset) {
        return jdbc.sql(SELECT + "WHERE published ORDER BY published_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("limit", limit)
                .param("offset", offset)
                .query(MAPPER)
                .list();
    }

    public long countPublished() {
        return jdbc.sql("SELECT count(*) FROM blog_post WHERE published").query(Long.class).single();
    }

    /** Whether another article than {@code id} (null = any) has the address. */
    public boolean slugTaken(String slug, Long id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM blog_post WHERE slug = :slug AND id <> :id)")
                .param("slug", slug)
                .param("id", id == null ? -1L : id)
                .query(Boolean.class)
                .single();
    }

    public long insertImage(long postId, String storagePath) {
        return jdbc.sql("INSERT INTO blog_image (post_id, storage_path) VALUES (:postId, :path) RETURNING id")
                .param("postId", postId)
                .param("path", storagePath)
                .query(Long.class)
                .single();
    }

    public List<ImageRow> findImages(long postId) {
        return jdbc.sql("SELECT id, storage_path FROM blog_image WHERE post_id = :postId ORDER BY id")
                .param("postId", postId)
                .query((rs, n) -> new ImageRow(rs.getLong("id"), rs.getString("storage_path")))
                .list();
    }

    /** Deletes the photo's row and returns its storage path; empty when the article has no such photo. */
    public Optional<String> deleteImage(long postId, long imageId) {
        return jdbc.sql("DELETE FROM blog_image WHERE id = :id AND post_id = :postId RETURNING storage_path")
                .param("id", imageId)
                .param("postId", postId)
                .query(String.class)
                .optional();
    }

    /** Gives the photo another file and returns the old one's path; empty when the article has no such photo. */
    public Optional<String> replaceImage(long postId, long imageId, String storagePath) {
        return jdbc.sql("""
                        WITH old AS (
                            SELECT id, storage_path FROM blog_image WHERE id = :id AND post_id = :postId FOR UPDATE
                        )
                        UPDATE blog_image i SET storage_path = :path FROM old WHERE i.id = old.id
                        RETURNING old.storage_path""")
                .param("id", imageId)
                .param("postId", postId)
                .param("path", storagePath)
                .query(String.class)
                .optional();
    }

    public record ImageRow(long id, String storagePath) {
    }

    /** The editable columns. */
    public record Fields(String slug, String title, String excerpt, String body, String seoTitle,
                         String seoDescription, boolean published) {

        Map<String, Object> params() {
            Map<String, Object> p = new HashMap<>();
            p.put("slug", slug);
            p.put("title", title);
            p.put("excerpt", excerpt);
            p.put("body", body);
            p.put("seoTitle", seoTitle);
            p.put("seoDescription", seoDescription);
            p.put("published", published);
            return p;
        }
    }
}
