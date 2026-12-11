package com.premiumcars.importing.source.autowini;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.premiumcars.config.AppProperties;
import com.sun.net.httpserver.HttpServer;

/**
 * autowini lets the posting script's requests (Python requests: its user agent, an accept-anything Accept header,
 * "Accept-Encoding: gzip, deflate") through and answered 403 to ours. The client must send the same headers and
 * read compressed answers.
 */
class AutowiniClientTest {

    static final String SCRIPT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private HttpServer server;
    private String base;
    private final Map<String, String> seen = new ConcurrentHashMap<>();

    private final AutowiniClient client = new AutowiniClient(new AppProperties(null, null, null, null,
            new AppProperties.Importer(SCRIPT_UA, 5, 10, new AppProperties.Browser(false, 5),
                    new AppProperties.Autowini("user", "pass")), null));

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            var h = ex.getRequestHeaders();
            seen.put("ua", String.valueOf(h.getFirst("User-Agent")));
            seen.put("accept", String.valueOf(h.getFirst("Accept")));
            seen.put("encoding", String.valueOf(h.getFirst("Accept-Encoding")));
            boolean likeScript = SCRIPT_UA.equals(h.getFirst("User-Agent"))
                    && String.valueOf(h.getFirst("Accept-Encoding")).contains("gzip");
            byte[] html = "<html><dt>Make</dt><dd>Kia</dd> Корея</html>".getBytes(StandardCharsets.UTF_8);
            if (!likeScript) {
                ex.sendResponseHeaders(403, -1);
                ex.close();
                return;
            }
            boolean deflate = ex.getRequestURI().getPath().contains("deflate");
            byte[] body = deflate ? deflate(html) : gzip(html);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=UTF-8");
            ex.getResponseHeaders().add("Content-Encoding", deflate ? "deflate" : "gzip");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sendsTheScriptsHeadersAndReadsGzip() {
        AutowiniClient.Page page = client.get(base + "/Cars/IC1/cars-detail");

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body()).contains("<dd>Kia</dd>").contains("Корея");
        assertThat(seen).containsEntry("ua", SCRIPT_UA)
                .containsEntry("accept", "*/*")
                .containsEntry("encoding", "gzip, deflate");
    }

    @Test
    void readsDeflate() {
        assertThat(client.get(base + "/deflate").body()).contains("<dd>Kia</dd>");
    }

    private static byte[] gzip(byte[] data) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(out)) {
            gz.write(data);
        }
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] data) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var d = new DeflaterOutputStream(out)) {
            d.write(data);
        }
        return out.toByteArray();
    }

    @Test
    void readsThePriceFromTheApiAnswer() {
        var plain = AutowiniClient.parsePrices("""
                {"status":200,"data":{"listingId":"IC5341711","prices":{"bisPrice":16377,"bisPriceBasic":16377,
                 "isEventItem":false,"bisPriceWithDiscount":16000}}}""");
        assertThat(plain.bisPrice()).isEqualByComparingTo("16377");
        assertThat(plain.discountedPrice()).isNull(); // not an event item

        var event = AutowiniClient.parsePrices("""
                {"data":{"prices":{"bisPrice":"16,377","isEventItem":true,"bisPriceWithDiscount":15877}}}""");
        assertThat(event.bisPrice()).isEqualByComparingTo("16377");
        assertThat(event.discountedPrice()).isEqualByComparingTo("15877");

        // hidden for the member, missing, or not JSON: no price
        assertThat(AutowiniClient.parsePrices("{\"data\":{\"prices\":{\"bisPrice\":null}}}")).isNull();
        assertThat(AutowiniClient.parsePrices("{\"data\":{}}")).isNull();
        assertThat(AutowiniClient.parsePrices("<html>error</html>")).isNull();
    }

    @Test
    void countryOfTheCountryInfoCookie() {
        assertThat(AutowiniClient.countrySubCode(
                "{\"country_code\":\"BG\",\"country_nm\":\"Bulgaria\",\"country_subCode\":\"C0280\"}"))
                .isEqualTo("C0280");
        // as the browser stores it: the JSON as a quoted, escaped string
        assertThat(AutowiniClient.countrySubCode(
                "\"{\\\"country_code\\\":\\\"BG\\\",\\\"country_subCode\\\":\\\"C0280\\\"}\""))
                .isEqualTo("C0280");
        assertThat(AutowiniClient.countrySubCode("{\"country_code\":\"BG\"}")).isNull();
        assertThat(AutowiniClient.countrySubCode(null)).isNull();
    }

    @Test
    void readsAutowinisEuroRate() {
        assertThat(AutowiniClient.parseRate("""
                {"data":{"updateDate":"2026-10-24 09:00","rate":0.952,"ttl":3600}}""")).isEqualByComparingTo("0.952");
        assertThat(AutowiniClient.parseRate("{\"data\":{\"rate\":\"0.9520\"}}")).isEqualByComparingTo("0.952");
        assertThat(AutowiniClient.parseRate("{\"data\":0.95}")).isEqualByComparingTo("0.95");
        assertThat(AutowiniClient.parseRate("{\"data\":{\"rate\":1450.2}}")).isNull(); // not USD -> EUR
        assertThat(AutowiniClient.parseRate("{\"data\":{}}")).isNull();
        assertThat(AutowiniClient.parseRate("<html>error</html>")).isNull();
    }

    @Test
    void testParseItemImages_ContentAnswer_AllPhotosBySeq() {
        var images = AutowiniClient.parseItemImages("""
                {"result":"SUCCESS","data":{"totalImageCount":3,"images":[
                {"smallUrl":"https://imagebox.autowini.com/u/b_320.jpg","largeUrl":"https://imagebox.autowini.com/u/b_1024.jpg","seq":1},
                {"smallUrl":"https://imagebox.autowini.com/u/a_320.jpg","largeUrl":"https://imagebox.autowini.com/u/a_1024.jpg","seq":0},
                {"originalUrl":"https://imagebox.autowini.com/u/c.jpg","seq":2}]}}""");

        assertThat(images.urls()).containsExactly("https://imagebox.autowini.com/u/a_1024.jpg",
                "https://imagebox.autowini.com/u/b_1024.jpg", "https://imagebox.autowini.com/u/c.jpg");
        assertThat(images.total()).isEqualTo(3);
    }

    @Test
    void testParseItemImages_VisitorAnswer_FivePhotosOfTotal() {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            list.append(i == 0 ? "" : ",").append("{\"largeUrl\":\"https://imagebox.autowini.com/u/p").append(i)
                    .append("_1024.jpg\",\"seq\":").append(i).append('}');
        }
        var images = AutowiniClient.parseItemImages("{\"data\":{\"totalImageCount\":27,\"images\":[" + list + "]}}");

        assertThat(images.urls()).hasSize(5);
        assertThat(images.total()).isEqualTo(27);
    }

    @Test
    void testParseItemImages_NoImages_Null() {
        assertThat(AutowiniClient.parseItemImages("{\"data\":{}}")).isNull();
        assertThat(AutowiniClient.parseItemImages("<html></html>")).isNull();
    }

    @Test
    void testParseTokens_TokenAnswer_AccessRefreshAndExpiry() {
        var t = AutowiniClient.parseTokens("""
                {"access_token":"a1","expires_in":3600,"refresh_token":"r1","token_type":"Bearer"}""");

        assertThat(t).isEqualTo(new AutowiniClient.Tokens("a1", "r1", 3600));
        assertThat(AutowiniClient.parseTokens("{\"error\":\"invalid_grant\"}")).isNull();
    }

    @Test
    void testFragment_SilentCheckRedirect_StateAndCode() {
        var f = AutowiniClient.fragment(
                "https://www.autowini.com/silent-check-sso.html#state=s-1&session_state=x&code=c%2B1");

        assertThat(f).containsEntry("state", "s-1").containsEntry("code", "c+1");
        assertThat(AutowiniClient.fragment("https://www.autowini.com/silent-check-sso.html#error=login_required&state=s"))
                .containsEntry("error", "login_required").doesNotContainKey("code");
        assertThat(AutowiniClient.fragment("")).isEmpty();
    }
}
