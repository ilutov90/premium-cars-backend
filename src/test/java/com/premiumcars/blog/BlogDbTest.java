package com.premiumcars.blog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.premiumcars.blog.BlogDtos.AdminBlogPost;
import com.premiumcars.blog.BlogDtos.BlogImage;
import com.premiumcars.blog.BlogDtos.BlogPostRequest;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.media.ImageStorage;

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
    ImageStorage storage;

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

    @Test
    void testReplaceImage_NewPhoto_SameIdNewFileOldDeleted() throws Exception {
        AdminBlogPost post = service.create(request(uniqueTitle(), "Текст", true));
        BlogImage image = service.addImage(post.id(), photo());
        BlogImage untouched = service.addImage(post.id(), photo());
        String oldPath = repository.findImages(post.id()).getFirst().storagePath();

        BlogImage replaced = service.replaceImage(post.id(), image.id(), photo());

        assertThat(replaced.id()).isEqualTo(image.id());
        assertThat(replaced.url()).isNotEqualTo(image.url());
        assertThat(service.getPublic(post.slug()).images()).containsExactly(replaced, untouched);
        assertThatThrownBy(() -> storage.read(oldPath)).isInstanceOf(RuntimeException.class);
        assertThat(service.imageFile(post.id(), image.id()).bytes()).isEqualTo(photo());
    }

    @Test
    void testReplaceImage_OtherArticleOrBadFile_RefusedAndKept() throws Exception {
        AdminBlogPost post = service.create(request(uniqueTitle(), "Текст", true));
        AdminBlogPost other = service.create(request(uniqueTitle(), "Текст", true));
        BlogImage image = service.addImage(post.id(), photo());

        assertThatThrownBy(() -> service.replaceImage(other.id(), image.id(), photo()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.imageFile(other.id(), image.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.replaceImage(post.id(), image.id(), new byte[2000]))
                .isInstanceOf(BadRequestException.class);
        assertThat(service.getPublic(post.slug()).images()).containsExactly(image);
        assertThat(service.imageFile(post.id(), image.id()).bytes()).isEqualTo(photo());
    }

    @Test
    void testPhotoFiles_AdminOnly_ServedWithTypeAndNotCached() throws Exception {
        AdminBlogPost post = service.create(request(uniqueTitle(), "Текст", true));
        BlogImage image = service.addImage(post.id(), photo());
        String imageFile = "/api/admin/blog/" + post.id() + "/images/" + image.id() + "/file";
        String coverFile = "/api/admin/blog/" + post.id() + "/cover/file";

        mvc.perform(get(imageFile)).andExpect(status().isUnauthorized());
        mvc.perform(get(coverFile)).andExpect(status().isUnauthorized());
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/admin/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"test-admin-password-1\"}"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(get(coverFile).session(session)).andExpect(status().isNotFound());
        service.setCover(post.id(), photo());
        for (String path : new String[] {imageFile, coverFile}) {
            mvc.perform(get(path).session(session)).andExpect(status().isOk())
                    .andExpect(content().contentType("image/png"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().bytes(photo()));
        }
    }
}
