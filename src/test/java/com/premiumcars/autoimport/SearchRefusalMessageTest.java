package com.premiumcars.autoimport;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SearchRefusalMessageTest {

    @Test
    void testRefusalDetail_PageWithTitle_QuotesTheTitle() {
        String page = "<!DOCTYPE html><html><head><title>\n Security Verification </title></head><body>x</body></html>";
        assertThat(SearchHttp.refusalDetail(page)).isEqualTo("\"Security Verification\"");
    }

    @Test
    void testRefusalDetail_PageWithoutTitle_FirstEightyCharactersWithoutTags() {
        String page = "<html><body><p>" + "a".repeat(200) + "</p></body></html>";
        assertThat(SearchHttp.refusalDetail(page)).isEqualTo("a".repeat(80));
    }

    @Test
    void testRefusalDetail_BlankTitle_FallsBackToText() {
        assertThat(SearchHttp.refusalDetail("<html><title> </title>Oops, limited</html>")).isEqualTo("Oops, limited");
    }

    @Test
    void testRefusalDetail_ScriptInside_IsLeftOut() {
        assertThat(SearchHttp.refusalDetail("<script>var x=1;</script><b>Hello</b>")).isEqualTo("Hello");
    }

    @Test
    void testRefusalDetail_Null_IsEmpty() {
        assertThat(SearchHttp.refusalDetail(null)).isEmpty();
    }

    @Test
    void testRefusalReport_CheckPage_TitleLengthAndText() {
        String page = "<html><title>Security Verification</title><script>x()</script><body>Please  verify\nyou are human</body></html>";
        assertThat(SearchHttp.refusalReport(page)).isEqualTo("title \"Security Verification\", " + page.length()
                + " chars, text \"Security Verification Please verify you are human\"");
    }

    @Test
    void testRefusalReport_LongText_SnippetTruncated() {
        String report = SearchHttp.refusalReport("<p>" + "a".repeat(1000) + "</p>");
        assertThat(report).contains("text \"" + "a".repeat(SearchHttp.SNIPPET) + "\"");
        assertThat(report).doesNotContain("a".repeat(SearchHttp.SNIPPET + 1));
    }

    @Test
    void testLimit_LongMessage_Truncated() {
        assertThat(SearchHttp.limit("b".repeat(5000))).hasSize(SearchHttp.MAX_MESSAGE).endsWith("...");
        assertThat(SearchHttp.limit("short")).isEqualTo("short");
    }

    @Test
    void testFirstLine_StackTrace_OnlyFirstLine() {
        assertThat(SearchHttp.firstLine("boom\n  at a\n  at b")).isEqualTo("boom");
    }
}
