package com.premiumcars.blog;

import java.util.Map;
import java.util.regex.Pattern;

import com.premiumcars.seo.SeoSlugs;

/**
 * What is worked out from an article's title and text. The text is a small markup the frontend renders
 * ({@code src/lib/blog-markup.ts}): "## " and "### " headings, "- " and "1. " lists, "> " quotes, "**bold**",
 * "*italic*", "[text](address)" links and "![description](image:12)" photos. It never holds HTML.
 */
final class BlogText {

    static final int EXCERPT_LENGTH = 180;
    private static final int SLUG_LENGTH = 80;
    private static final int WORDS_PER_MINUTE = 180;

    private static final Pattern PHOTO = Pattern.compile("!\\[[^\\]]*\\]\\([^)\\s]*\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)\\s]*\\)");
    private static final Pattern HEADING_LINE = Pattern.compile("(?m)^#{1,6}\\s.*$");
    private static final Pattern LINE_MARK = Pattern.compile("(?m)^\\s*(?:-|>|\\d+\\.)\\s+");

    /** The official Bulgarian transliteration, letter by letter. */
    private static final Map<Character, String> LATIN = Map.ofEntries(
            Map.entry('а', "a"), Map.entry('б', "b"), Map.entry('в', "v"), Map.entry('г', "g"),
            Map.entry('д', "d"), Map.entry('е', "e"), Map.entry('ж', "zh"), Map.entry('з', "z"),
            Map.entry('и', "i"), Map.entry('й', "y"), Map.entry('к', "k"), Map.entry('л', "l"),
            Map.entry('м', "m"), Map.entry('н', "n"), Map.entry('о', "o"), Map.entry('п', "p"),
            Map.entry('р', "r"), Map.entry('с', "s"), Map.entry('т', "t"), Map.entry('у', "u"),
            Map.entry('ф', "f"), Map.entry('х', "h"), Map.entry('ц', "ts"), Map.entry('ч', "ch"),
            Map.entry('ш', "sh"), Map.entry('щ', "sht"), Map.entry('ъ', "a"), Map.entry('ь', "y"),
            Map.entry('ю', "yu"), Map.entry('я', "ya"));

    private BlogText() {
    }

    /** The title in Latin letters, cut at a word; "statiya" when nothing is left of it. */
    static String slug(String title) {
        StringBuilder latin = new StringBuilder();
        for (char c : title.toCharArray()) {
            String letter = LATIN.get(Character.toLowerCase(c));
            latin.append(letter != null ? letter : c);
        }
        String slug = SeoSlugs.of(latin.toString());
        if (slug.length() > SLUG_LENGTH) {
            int end = slug.lastIndexOf('-', SLUG_LENGTH);
            slug = slug.substring(0, end > 0 ? end : SLUG_LENGTH);
        }
        return slug.isEmpty() ? "statiya" : slug;
    }

    /** The article's words without the markup, photos and headings, on one line. */
    static String plain(String body) {
        String text = PHOTO.matcher(body).replaceAll(" ");
        text = HEADING_LINE.matcher(text).replaceAll(" ");
        text = LINK.matcher(text).replaceAll("$1");
        text = LINE_MARK.matcher(text).replaceAll("");
        return text.replace("*", "").replaceAll("\\s+", " ").trim();
    }

    /** The start of the article, cut at a word. */
    static String excerpt(String body) {
        String text = plain(body);
        if (text.length() <= EXCERPT_LENGTH) {
            return text;
        }
        int end = text.lastIndexOf(' ', EXCERPT_LENGTH);
        return text.substring(0, end > 0 ? end : EXCERPT_LENGTH).replaceAll("[\\s,.;:–-]+$", "") + "…";
    }

    static int readingMinutes(String body) {
        String text = plain(body);
        int words = text.isEmpty() ? 0 : text.split(" ").length;
        return Math.max(1, Math.round((float) words / WORDS_PER_MINUTE));
    }
}
