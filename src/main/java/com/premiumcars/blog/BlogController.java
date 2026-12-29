package com.premiumcars.blog;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.premiumcars.blog.BlogDtos.AdminBlogPost;
import com.premiumcars.blog.BlogDtos.AdminBlogRow;
import com.premiumcars.blog.BlogDtos.BlogArticle;
import com.premiumcars.blog.BlogDtos.BlogCard;
import com.premiumcars.blog.BlogDtos.BlogImage;
import com.premiumcars.blog.BlogDtos.BlogPostRequest;
import com.premiumcars.blog.BlogDtos.BlogSitemapEntry;
import com.premiumcars.common.PageResponse;

import jakarta.validation.Valid;

/** The blog: the published articles for the site, all of them (drafts too) for the admin panel. */
@RestController
public class BlogController {

    private final BlogService service;

    public BlogController(BlogService service) {
        this.service = service;
    }

    /** Newest first; {@code page} is 0-based. */
    @GetMapping("/api/public/blog")
    public PageResponse<BlogCard> listPublic(@RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "12") int size) {
        return service.listPublic(page, size);
    }

    /** 404 for a draft too. */
    @GetMapping("/api/public/blog/{slug}")
    public BlogArticle getPublic(@PathVariable String slug) {
        return service.getPublic(slug);
    }

    @GetMapping("/api/public/sitemap/blog")
    public List<BlogSitemapEntry> sitemap() {
        return service.sitemap();
    }

    @GetMapping("/api/admin/blog")
    public List<AdminBlogRow> list() {
        return service.listAdmin();
    }

    @GetMapping("/api/admin/blog/{id}")
    public AdminBlogPost get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/api/admin/blog")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminBlogPost create(@Valid @RequestBody BlogPostRequest request) {
        return service.create(request);
    }

    @PutMapping("/api/admin/blog/{id}")
    public AdminBlogPost update(@PathVariable long id, @Valid @RequestBody BlogPostRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/api/admin/blog/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }

    /** The main photo as the request body (Content-Type image/jpeg, image/png or image/webp). */
    @PutMapping(value = "/api/admin/blog/{id}/cover",
            consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE, "image/webp",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE})
    public AdminBlogPost setCover(@PathVariable long id, @RequestBody byte[] photo) {
        return service.setCover(id, photo);
    }

    @DeleteMapping("/api/admin/blog/{id}/cover")
    public AdminBlogPost deleteCover(@PathVariable long id) {
        return service.deleteCover(id);
    }

    /** A photo for the text, as the request body. */
    @PostMapping(value = "/api/admin/blog/{id}/images",
            consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE, "image/webp",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE})
    @ResponseStatus(HttpStatus.CREATED)
    public BlogImage addImage(@PathVariable long id, @RequestBody byte[] photo) {
        return service.addImage(id, photo);
    }

    /** Replaces a photo of the text in place, the new one as the request body. */
    @PutMapping(value = "/api/admin/blog/{id}/images/{imageId}",
            consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE, "image/webp",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE})
    public BlogImage replaceImage(@PathVariable long id, @PathVariable long imageId, @RequestBody byte[] photo) {
        return service.replaceImage(id, imageId, photo);
    }

    /** The photo's bytes from our own origin: the admin panel's photo editor cannot read another origin's pixels. */
    @GetMapping("/api/admin/blog/{id}/images/{imageId}/file")
    public ResponseEntity<byte[]> imageFile(@PathVariable long id, @PathVariable long imageId) {
        return file(service.imageFile(id, imageId));
    }

    @GetMapping("/api/admin/blog/{id}/cover/file")
    public ResponseEntity<byte[]> coverFile(@PathVariable long id) {
        return file(service.coverFile(id));
    }

    private static ResponseEntity<byte[]> file(BlogService.PhotoFile photo) {
        String type = switch (photo.extension()) {
            case "png" -> MediaType.IMAGE_PNG_VALUE;
            case "webp" -> "image/webp";
            default -> MediaType.IMAGE_JPEG_VALUE;
        };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type)).cacheControl(CacheControl.noStore())
                .body(photo.bytes());
    }

    @DeleteMapping("/api/admin/blog/{id}/images/{imageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteImage(@PathVariable long id, @PathVariable long imageId) {
        service.deleteImage(id, imageId);
    }
}
