package com.premiumcars.blog;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import com.premiumcars.blog.BlogDtos.AdminBlogPost;
import com.premiumcars.blog.BlogDtos.AdminBlogRow;
import com.premiumcars.blog.BlogDtos.BlogArticle;
import com.premiumcars.blog.BlogDtos.BlogCard;
import com.premiumcars.blog.BlogDtos.BlogImage;
import com.premiumcars.blog.BlogDtos.BlogPostRequest;
import com.premiumcars.blog.BlogDtos.BlogSitemapEntry;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.common.PageResponse;
import com.premiumcars.media.ImageDownloader;
import com.premiumcars.media.ImageStorage;

/**
 * The site's blog. The admins write articles with photos; customers see the published ones. Each change is one SQL
 * statement, so there is no transaction around the photo files.
 */
@Service
public class BlogService {

    private static final Logger log = LoggerFactory.getLogger(BlogService.class);
    static final int MAX_PAGE_SIZE = 50;
    /** The limit of one sitemap file. */
    private static final int MAX_SITEMAP = 50_000;

    private final BlogRepository repo;
    private final ImageStorage storage;

    public BlogService(BlogRepository repo, ImageStorage storage) {
        this.repo = repo;
        this.storage = storage;
    }

    public PageResponse<BlogCard> listPublic(int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return PageResponse.of(repo.findPublished(s, (long) p * s), p, s, repo.countPublished(), this::toCard);
    }

    public BlogArticle getPublic(String slug) {
        BlogPost b = repo.findPublished(slug)
                .orElseThrow(() -> new NotFoundException("Article not found: " + slug));
        String excerpt = excerpt(b);
        return new BlogArticle(b.slug(), b.title(), excerpt, b.body(), url(b.coverPath()), images(b.id()),
                b.seoTitle() != null ? b.seoTitle() : b.title(),
                b.seoDescription() != null ? b.seoDescription() : excerpt,
                BlogText.readingMinutes(b.body()), b.publishedAt(), b.updatedAt());
    }

    public List<BlogSitemapEntry> sitemap() {
        return repo.findPublished(MAX_SITEMAP, 0).stream()
                .map(b -> new BlogSitemapEntry(b.slug(), b.updatedAt(), url(b.coverPath())))
                .toList();
    }

    public List<AdminBlogRow> listAdmin() {
        return repo.findAll().stream()
                .map(b -> new AdminBlogRow(b.id(), b.slug(), b.title(), url(b.coverPath()), b.published(),
                        b.publishedAt(), b.updatedAt()))
                .toList();
    }

    public AdminBlogPost get(long id) {
        BlogPost b = find(id);
        return new AdminBlogPost(b.id(), b.slug(), b.title(), b.excerpt(), b.body(), url(b.coverPath()),
                images(id), b.seoTitle(), b.seoDescription(), b.published(), b.publishedAt(), b.createdAt(),
                b.updatedAt());
    }

    public AdminBlogPost create(BlogPostRequest r) {
        long id = repo.insert(fields(r, freeSlug(r.title(), null)));
        log.info("Blog article #{} added ({})", id, r.published() ? "published" : "draft");
        return get(id);
    }

    /** The address follows the title until the first publishing, then stays: it may be linked and indexed. */
    public AdminBlogPost update(long id, BlogPostRequest r) {
        BlogPost b = find(id);
        String slug = b.publishedAt() == null ? freeSlug(r.title(), id) : b.slug();
        if (!repo.update(id, fields(r, slug))) {
            throw notFound(id);
        }
        return get(id);
    }

    public void delete(long id) {
        BlogPost b = find(id);
        var images = repo.findImages(id);
        repo.delete(id);
        if (b.coverPath() != null) {
            storage.delete(b.coverPath());
        }
        images.forEach(i -> storage.delete(i.storagePath()));
    }

    /** Replaces the main photo with the uploaded bytes. */
    public AdminBlogPost setCover(long id, byte[] bytes) {
        BlogPost b = find(id);
        String path = store(id, bytes);
        if (!repo.updateCover(id, path)) { // deleted meanwhile
            storage.delete(path);
            throw notFound(id);
        }
        if (b.coverPath() != null) {
            storage.delete(b.coverPath());
        }
        return get(id);
    }

    public AdminBlogPost deleteCover(long id) {
        BlogPost b = find(id);
        repo.updateCover(id, null);
        if (b.coverPath() != null) {
            storage.delete(b.coverPath());
        }
        return get(id);
    }

    /** Adds a photo for the article's text. */
    public BlogImage addImage(long id, byte[] bytes) {
        find(id);
        String path = store(id, bytes);
        try {
            return new BlogImage(repo.insertImage(id, path), url(path));
        } catch (DataIntegrityViolationException e) { // deleted meanwhile
            storage.delete(path);
            throw notFound(id);
        }
    }

    /** Another file for a photo of the text; its id stays, so the text shows the new one where the old one was. */
    public BlogImage replaceImage(long id, long imageId, byte[] bytes) {
        imagePath(id, imageId);
        String path = store(id, bytes);
        String old = repo.replaceImage(id, imageId, path).orElse(null);
        if (old == null) { // deleted meanwhile
            storage.delete(path);
            throw imageNotFound(imageId);
        }
        storage.delete(old);
        return new BlogImage(imageId, url(path));
    }

    public PhotoFile coverFile(long id) {
        String path = find(id).coverPath();
        if (path == null) {
            throw new NotFoundException("The article has no main photo: " + id);
        }
        return file(path);
    }

    public PhotoFile imageFile(long id, long imageId) {
        return file(imagePath(id, imageId));
    }

    private PhotoFile file(String path) {
        return new PhotoFile(storage.read(path), path.substring(path.lastIndexOf('.') + 1));
    }

    private String imagePath(long id, long imageId) {
        return repo.findImages(id).stream().filter(i -> i.id() == imageId).findFirst()
                .orElseThrow(() -> imageNotFound(imageId)).storagePath();
    }

    private static NotFoundException imageNotFound(long imageId) {
        return new NotFoundException("Photo not found: " + imageId);
    }

    /** @param extension without the dot */
    public record PhotoFile(byte[] bytes, String extension) {
    }

    public void deleteImage(long id, long imageId) {
        String path = repo.deleteImage(id, imageId)
                .orElseThrow(() -> imageNotFound(imageId));
        storage.delete(path);
    }

    private String store(long id, byte[] bytes) {
        var image = ImageDownloader.accept(bytes)
                .filter(i -> List.of("jpg", "png", "webp").contains(i.extension()))
                .orElseThrow(() -> new BadRequestException("Not a complete JPEG, PNG or WebP photo (max 15 MB)"));
        return storage.store("blog/" + id, image.bytes(), image.extension());
    }

    private BlogRepository.Fields fields(BlogPostRequest r, String slug) {
        String body = r.body() == null ? "" : r.body().replace("\r\n", "\n").strip();
        if (r.published() && body.isEmpty()) {
            throw new BadRequestException("An article without text cannot be published");
        }
        return new BlogRepository.Fields(slug, r.title().trim(), trimToNull(r.excerpt()), body,
                trimToNull(r.seoTitle()), trimToNull(r.seoDescription()), r.published());
    }

    private String freeSlug(String title, Long id) {
        String base = BlogText.slug(title);
        String slug = base;
        for (int n = 2; repo.slugTaken(slug, id); n++) {
            slug = base + "-" + n;
        }
        return slug;
    }

    private BlogCard toCard(BlogPost b) {
        return new BlogCard(b.slug(), b.title(), excerpt(b), url(b.coverPath()), BlogText.readingMinutes(b.body()),
                b.publishedAt());
    }

    private static String excerpt(BlogPost b) {
        return b.excerpt() != null ? b.excerpt() : BlogText.excerpt(b.body());
    }

    private List<BlogImage> images(long id) {
        return repo.findImages(id).stream().map(i -> new BlogImage(i.id(), url(i.storagePath()))).toList();
    }

    private String url(String path) {
        return path == null ? null : storage.publicUrl(path);
    }

    private BlogPost find(long id) {
        return repo.findById(id).orElseThrow(() -> notFound(id));
    }

    private static NotFoundException notFound(long id) {
        return new NotFoundException("Article not found: " + id);
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
