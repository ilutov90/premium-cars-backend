package com.premiumcars.blog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BlogTextTest {

    @Test
    void testSlug_BulgarianTitle_Transliterated() {
        assertThat(BlogText.slug("Колко струва внос на кола от Южна Корея през 2027?"))
                .isEqualTo("kolko-struva-vnos-na-kola-ot-yuzhna-koreya-prez-2027");
        assertThat(BlogText.slug("Щъркел, йод & Škoda")).isEqualTo("shtarkel-yod-skoda");
    }

    @Test
    void testSlug_LongTitle_CutAtAWord() {
        String slug = BlogText.slug("дълга дума ".repeat(20));

        assertThat(slug).hasSizeLessThanOrEqualTo(80).endsWith("-dalga-duma");
    }

    @Test
    void testSlug_NothingUsable_FallbackName() {
        assertThat(BlogText.slug("???")).isEqualTo("statiya");
    }

    @Test
    void testExcerpt_MarkedUpText_PlainWords() {
        String body = """
                ## Заглавие
                ![кола](image:12)
                **Важно:** вижте [каталога](/cars).

                - първо
                - второ
                1. трето""";

        assertThat(BlogText.excerpt(body)).isEqualTo("Важно: вижте каталога. първо второ трето");
    }

    @Test
    void testExcerpt_LongText_CutAtAWord() {
        String excerpt = BlogText.excerpt("дума ".repeat(100));

        assertThat(excerpt).endsWith("дума…").hasSizeLessThanOrEqualTo(BlogText.EXCERPT_LENGTH + 1);
    }

    @Test
    void testReadingMinutes_WordCounts_AtLeastOne() {
        assertThat(BlogText.readingMinutes("")).isEqualTo(1);
        assertThat(BlogText.readingMinutes("дума ".repeat(900))).isEqualTo(5);
    }
}
