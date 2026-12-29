package com.premiumcars.blog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.premiumcars.blog.BlogDtos.AdminBlogPost;
import com.premiumcars.blog.BlogDtos.BlogImage;
import com.premiumcars.blog.BlogDtos.BlogPostRequest;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class BlogDbTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    BlogService service;

    @Autowired
    BlogRepository repository;

    @Autowired
    MockMvc mvc;

    private static String uniqueTitle() {
        return "Статия " + UUID.randomUUID();
    }

    private static BlogPostRequest request(String title, String body, boolean published) {
        return new BlogPostRequest(title, null, body, null, null, published);
    }

    private static byte[] photo() throws IOException {
        BufferedImage image = new BufferedImage(60, 60, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int i = 0; i < 3600; i++) {
            image.setRGB(i % 60, i / 60, random.nextInt());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    void testCreate_Draft_NotPublic() throws Exception {
        AdminBlogPost draft = service.create(request(uniqueTitle(), "Текст", false));

        assertThat(draft.publishedAt()).isNull();
        assertThat(service.listAdmin()).anyMatch(r -> r.id() == draft.id());
        assertThat(service.listPublic(0, 50).items()).noneMatch(c -> c.slug().equals(draft.slug()));
        assertThat(service.sitemap()).noneMatch(e -> e.slug().equals(draft.slug()));
        mvc.perform(get("/api/public/blog/" + draft.slug())).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/blog/" + draft.id())).andExpect(status().isUnauthorized());
    }

    @Test
    void testCreate_Published_PublicWithAutomaticTexts() throws Exception {
        String title = uniqueTitle();
        AdminBlogPost post = service.create(request(title, "**Първи** ред", true));

        mvc.perform(get("/api/public/blog/" + post.slug())).andExpect(status().isOk())
                .andExpect(jsonPath("$.seoTitle").value(title))
                .andExpect(jsonPath("$.seoDescription").value("Първи ред"))
                .andExpect(jsonPath("$.excerpt").value("Първи ред"))
                .andExpect(jsonPath("$.id").doesNotExist());
        assertThat(service.listPublic(0, 1).items().getFirst().slug()).isEqualTo(post.slug());
        assertThat(service.sitemap()).anyMatch(e -> e.slug().equals(post.slug()));
    }

    @Test
    void testCreate_PublishedWithoutText_Refused() {
        assertThatThrownBy(() -> service.create(request(uniqueTitle(), "  ", true)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testCreate_SameTitle_NumberedSlug() {
        String title = uniqueTitle();
        AdminBlogPost first = service.create(request(title, "а", false));
        AdminBlogPost second = service.create(request(title, "б", false));

        assertThat(second.slug()).isEqualTo(first.slug() + "-2");
        assertThat(service.update(first.id(), request(title, "в", false)).slug()).isEqualTo(first.slug());
    }

    @Test
    void testUpdate_TitleChanged_SlugFixedAfterPublishing() {
        AdminBlogPost draft = service.create(request(uniqueTitle(), "Текст", false));
        AdminBlogPost published = service.update(draft.id(), request(uniqueTitle(), "Текст", true));
        AdminBlogPost hidden = service.update(draft.id(), request(uniqueTitle(), "Текст", false));
        AdminBlogPost again = service.update(draft.id(), request(uniqueTitle(), "Текст", true));

        assertThat(published.slug()).isNotEqualTo(draft.slug());
        assertThat(hidden.slug()).isEqualTo(published.slug());
        assertThat(again.slug()).isEqualTo(published.slug());
        assertThat(again.publishedAt()).isEqualTo(published.publishedAt());
    }

    @Test
    void testSetCover_Photo_StoredReplacedAndRemoved() throws Exception {
        AdminBlogPost post = service.create(request(uniqueTitle(), "Текст", true));

        String first = service.setCover(post.id(), photo()).coverUrl();
        String second = service.setCover(post.id(), photo()).coverUrl();

        assertThat(first).isNotBlank().isNotEqualTo(second);
        assertThat(service.getPublic(post.slug()).coverUrl()).isEqualTo(second);
        assertThat(service.deleteCover(post.id()).coverUrl()).isNull();
        assertThatThrownBy(() -> service.setCover(post.id(), new byte[2000]))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testAddImage_Photo_ListedAndDeletedWithItsArticleOnly() throws Exception {
        AdminBlogPost post = service.create(request(uniqueTitle(), "Текст", true));
        AdminBlogPost other = service.create(request(uniqueTitle(), "Текст", true));
        BlogImage kept = service.addImage(post.id(), photo());
        BlogImage removed = service.addImage(post.id(), photo());

        assertThatThrownBy(() -> service.deleteImage(other.id(), removed.id()))
                .isInstanceOf(NotFoundException.class);
        service.deleteImage(post.id(), removed.id());

        assertThat(service.getPublic(post.slug()).images()).containsExactly(kept);
        service.delete(post.id());
        assertThat(repository.findImages(post.id())).isEmpty();
        assertThatThrownBy(() -> service.get(post.id())).isInstanceOf(NotFoundException.class);
    }
}
