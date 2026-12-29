package com.premiumcars.blog;

import java.time.Instant;

/**
 * One row of {@code blog_post}: an article of the site's blog.
 *
 * @param slug           the article's address, made from the title; fixed once the article was published
 * @param excerpt        the short text on the cards; null = the start of the article
 * @param body           the article in the small markup of {@link BlogText}
 * @param coverPath      storage path of the main photo (see {@code ImageStorage}); null = none
 * @param seoTitle       title for search engines; null = the title
 * @param seoDescription description for search engines; null = the excerpt
 * @param publishedAt    when it was first published; null = never
 */
public record BlogPost(
        long id,
        String slug,
        String title,
        String excerpt,
        String body,
        String coverPath,
        String seoTitle,
        String seoDescription,
        boolean published,
        Instant publishedAt,
        Instant createdAt,
        Instant updatedAt
) {
}
