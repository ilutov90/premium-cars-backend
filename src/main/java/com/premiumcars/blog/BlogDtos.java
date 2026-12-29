package com.premiumcars.blog;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class BlogDtos {

    private BlogDtos() {
    }

    /** Create or change an article. Blank optional texts are automatic (see {@link BlogPost}). */
    public record BlogPostRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 400) String excerpt,
            @Size(max = 100_000) String body,
            @Size(max = 160) String seoTitle,
            @Size(max = 320) String seoDescription,
            boolean published
    ) {
    }

    /** A photo inside an article; the text names it "image:{id}". */
    public record BlogImage(long id, String url) {
    }

    /** A card of the public blog. */
    public record BlogCard(String slug, String title, String excerpt, String coverUrl, int readingMinutes,
                           Instant publishedAt) {
    }

    /** A published article; {@code seoTitle} and {@code seoDescription} are always filled in. */
    public record BlogArticle(String slug, String title, String excerpt, String body, String coverUrl,
                              List<BlogImage> images, String seoTitle, String seoDescription, int readingMinutes,
                              Instant publishedAt, Instant updatedAt) {
    }

    public record BlogSitemapEntry(String slug, Instant updatedAt, String imageUrl) {
    }

    public record AdminBlogRow(long id, String slug, String title, String coverUrl, boolean published,
                               Instant publishedAt, Instant updatedAt) {
    }

    /** The article as saved: a null text is an automatic one. */
    public record AdminBlogPost(long id, String slug, String title, String excerpt, String body, String coverUrl,
                                List<BlogImage> images, String seoTitle, String seoDescription, boolean published,
                                Instant publishedAt, Instant createdAt, Instant updatedAt) {
    }
}
