package com.premiumcars.importing.source.autowini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.premiumcars.config.AppProperties;
import com.premiumcars.importing.SourceBlockedException;
import com.premiumcars.importing.browser.BrowserFetch;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class AutowiniSessionTest {

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final BrowserFetch browser = mock(BrowserFetch.class);
    private HttpServer server;
    private AutowiniClient client;
    private volatile int signInStatus = 200;
    private volatile String signInAnswer = "{\"result\":\"SUCCESS\"}";
    private volatile String signInBody;
    private volatile String signInHeader;
    private volatile String validSession = "s1";
    private volatile int refreshStatus = 200;
    private volatile int contentStatus = 200;
    private volatile boolean dropSignIn;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/auth/web/sessions", ex -> {
            requests.add("sign-in");
            if (dropSignIn) {
                ex.close();
                return;
            }
            signInBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            signInHeader = ex.getRequestHeaders().getFirst("X-AW-Request");
            if (signInStatus == 200) {
                ex.getResponseHeaders().add("Set-Cookie", "AW=" + validSession + "; Path=/; HttpOnly");
            }
            answer(ex, signInStatus, signInAnswer);
        });
        server.createContext("/auth/web/sessions/refresh", ex -> {
            requests.add("refresh");
            if (refreshStatus == 200) {
                ex.getResponseHeaders().add("Set-Cookie", "AW=" + validSession + "; Path=/; HttpOnly");
            }
            answer(ex, refreshStatus, "{}");
        });
        server.createContext("/detail/items/", ex -> {
            requests.add("content");
            boolean member = ("AW=" + validSession).equals(ex.getRequestHeaders().getFirst("Cookie"));
            answer(ex, contentStatus, contentStatus == 200 ? content(member ? 12 : 5) : "<html>denied</html>");
        });
        server.createContext("/detail/v1/items/", ex -> {
            requests.add("price");
            String cookie = ex.getRequestHeaders().getFirst("Cookie");
            answer(ex, cookie == null || cookie.equals("AW=" + validSession) ? 200 : 401, "{\"data\":{\"prices\":{\"bisPrice\":4193}}}");
        });
        server.start();
        client = client("user", "pass");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private AutowiniClient client(String user, String password) {
        return new AutowiniClient(new AppProperties(null, null, null, null,
                new AppProperties.Importer("UA", 5, 10, new AppProperties.Browser(false, 5),
                        new AppProperties.Autowini(user, password)), null), browser,
                "http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static void answer(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private static String content(int photos) {
        return "{\"data\":{\"totalImageCount\":12,\"images\":[" + IntStream.range(0, photos)
                .mapToObj(i -> "{\"largeUrl\":\"https://imagebox.autowini.com/p" + i + "_1024.jpg\",\"seq\":" + i + "}")
                .collect(Collectors.joining(",")) + "]}}";
    }

    @Test
    void testPriceCheck_DiscountForMembersOnly_BothPricesShown() {
        server.removeContext("/detail/v1/items/");
        server.createContext("/detail/v1/items/", ex -> {
            boolean member = ex.getRequestHeaders().getFirst("Cookie") != null;
            answer(ex, 200, "{\"data\":{\"prices\":{\"bisPrice\":" + (member ? 30607 : 31472)
                    + ",\"externalCompanyDiscount\":" + (member ? 865 : 0) + "},\"isLogin\":" + member
                    + ",\"ipCountryName\":\"Austria\"}}");
        });
        server.createContext("/items/", ex -> answer(ex, 403, "<html>denied</html>"));

        client.priceCheck("IC1");
        var check = client.priceCheck("IC1");

        assertThat(check.visitor()).isEqualTo(new AutowiniClient.PriceAnswer(200, false, "Austria",
                new java.math.BigDecimal("31472"), java.math.BigDecimal.ZERO, 403, null));
        assertThat(check.member()).isEqualTo(new AutowiniClient.PriceAnswer(200, true, "Austria",
                new java.math.BigDecimal("30607"), new java.math.BigDecimal("865"), 403, null));
    }

    @Test
    void testPriceCheck_SignInRefused_VisitorOnly() {
        signInStatus = 401;

        var check = client.priceCheck("IC1");

        assertThat(check.visitor().bisPrice()).isEqualByComparingTo("4193");
        assertThat(check.member()).isNull();
        assertThat(check.signIn().problem()).isNotNull();
    }

    @Test
    void testItemPrices_SignedOut_PriceWithoutSignIn() {
        assertThat(client.itemPrices("IC1").bisPrice()).isEqualByComparingTo("4193");
        assertThat(requests).containsExactly("price");
        assertThat(client.lastSignIn()).isNull();
    }

    @Test
    void testItemImages_MemberSession_AllPhotosWithOneSignIn() {
        assertThat(client.itemImages("IC1").urls()).hasSize(12);
        assertThat(client.itemImages("IC2").urls()).hasSize(12);

        assertThat(requests).containsExactly("sign-in", "content", "content");
        assertThat(signInBody).isEqualTo("{\"username\":\"user\",\"password\":\"pass\",\"rememberMe\":true}");
        assertThat(signInHeader).isEqualTo("1");
        assertThat(client.lastSignIn().problem()).isNull();
    }

    @Test
    void testItemImages_WrongPassword_FirstPhotosAndNoSecondSignIn() {
        signInStatus = 401;

        AutowiniClient.ItemImages images = client.itemImages("IC1");
        client.itemImages("IC2");

        assertThat(images.urls()).hasSize(5);
        assertThat(images.total()).isEqualTo(12);
        assertThat(requests).containsExactly("sign-in", "content", "content");
        assertThat(client.lastSignIn().problem()).isEqualTo(AutowiniClient.Problem.WRONG_PASSWORD);
        verify(browser, never()).fetch(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void testItemImages_NoCredentials_FirstPhotosWithoutSignIn() {
        client = client("", "");

        assertThat(client.itemImages("IC1").urls()).hasSize(5);
        assertThat(requests).containsExactly("content");
        assertThat(client.lastSignIn().problem()).isEqualTo(AutowiniClient.Problem.NOT_CONFIGURED);
    }

    @Test
    void testItemImages_SessionJustSignedInStillShort_NoSignInLoop() {
        assertThat(client.itemImages("IC1").urls()).hasSize(12);
        validSession = "s2";

        assertThat(client.itemImages("IC2").urls()).hasSize(5);
        assertThat(client.itemImages("IC3").urls()).hasSize(5);
        assertThat(requests).filteredOn("sign-in"::equals).hasSize(1);
    }

    @Test
    void testItemImages_PlainSignInRefused_PhotosThroughTheBrowser() {
        signInStatus = 403;
        signInAnswer = "<html>Access Denied</html>";
        when(browser.enabled()).thenReturn(true);
        when(browser.fetch(eq(AutowiniClient.SIGN_IN_PAGE), eq("POST"), endsWith("/auth/web/sessions"),
                contains("\"password\""), any())).thenReturn(new BrowserFetch.Answer(200, "{}"));
        when(browser.fetch(eq(AutowiniClient.SIGN_IN_PAGE), eq("GET"), endsWith("/detail/items/IC1/content"),
                any(), any())).thenReturn(new BrowserFetch.Answer(200, content(12)));

        assertThat(client.itemImages("IC1").urls()).hasSize(12);
        assertThat(client.lastSignIn().browser()).isTrue();
        assertThat(client.lastSignIn().problem()).isNull();
    }

    @Test
    void testItemImages_PlainRequestRefusedAfterSignIn_SessionMovesToTheBrowser() {
        contentStatus = 403;
        when(browser.enabled()).thenReturn(true);
        when(browser.fetch(anyString(), eq("POST"), anyString(), any(), any()))
                .thenReturn(new BrowserFetch.Answer(200, "{}"));
        when(browser.fetch(anyString(), eq("GET"), anyString(), any(), any()))
                .thenReturn(new BrowserFetch.Answer(200, content(12)));

        assertThat(client.itemImages("IC1").urls()).hasSize(12);
        assertThat(client.lastSignIn().browser()).isTrue();
    }

    @Test
    void testItemPrices_AfterMoveToTheBrowserPlainSessionEnds_StillReadAsVisitor() {
        testItemImages_PlainRequestRefusedAfterSignIn_SessionMovesToTheBrowser();
        contentStatus = 200;
        requests.clear();
        validSession = "s2";

        assertThat(client.itemPrices("IC1").bisPrice()).isEqualByComparingTo("4193");
        assertThat(client.itemPrices("IC2").bisPrice()).isEqualByComparingTo("4193");
        assertThat(requests).containsExactly("price", "price");
    }

    @Test
    void testItemPrices_EndedSessionNotRenewed_ReadAsVisitor() {
        client.itemImages("IC1");
        validSession = "s2";
        refreshStatus = 401;
        requests.clear();

        assertThat(client.itemPrices("IC1").bisPrice()).isEqualByComparingTo("4193");
        assertThat(client.itemPrices("IC2").bisPrice()).isEqualByComparingTo("4193");
        assertThat(requests).containsExactly("price", "price", "price");
    }

    @Test
    void testItemImages_RefusedWithoutBrowser_BlockedException() {
        contentStatus = 403;

        assertThatThrownBy(() -> client.itemImages("IC1")).isInstanceOf(SourceBlockedException.class);
    }

    @Test
    void testItemImages_PlainSignInHangsUp_PhotosThroughTheBrowser() {
        dropSignIn = true;
        when(browser.enabled()).thenReturn(true);
        when(browser.fetch(anyString(), eq("POST"), anyString(), any(), any()))
                .thenReturn(new BrowserFetch.Answer(200, "{}"));
        when(browser.fetch(anyString(), eq("GET"), anyString(), any(), any()))
                .thenReturn(new BrowserFetch.Answer(200, content(12)));

        assertThat(client.itemImages("IC1").urls()).hasSize(12);
    }

    @Test
    void testItemImages_BrowserFails_FirstPhotos() {
        signInStatus = 403;
        when(browser.enabled()).thenReturn(true);
        when(browser.fetch(anyString(), anyString(), anyString(), any(), any()))
                .thenThrow(new IllegalStateException("no browser"));

        assertThat(client.itemImages("IC1").urls()).hasSize(5);
        assertThat(client.lastSignIn().problem()).isEqualTo(AutowiniClient.Problem.FAILED);
    }

    @Test
    void testProblem_Answers_NamedProblems() {
        assertThat(AutowiniClient.problem(page(204, ""))).isNull();
        assertThat(AutowiniClient.problem(page(403, "{\"errorCode\":\"PASSWORD_CHANGE_REQUIRED\"}")))
                .isEqualTo(AutowiniClient.Problem.PASSWORD_CHANGE);
        assertThat(AutowiniClient.problem(page(200, "<html>check</html>")))
                .isEqualTo(AutowiniClient.Problem.REFUSED);
        assertThat(AutowiniClient.problem(page(429, ""))).isEqualTo(AutowiniClient.Problem.TOO_MANY_ATTEMPTS);
        assertThat(AutowiniClient.problem(page(500, "{}"))).isEqualTo(AutowiniClient.Problem.FAILED);
        assertThat(AutowiniClient.problem(null)).isEqualTo(AutowiniClient.Problem.FAILED);
    }

    private static AutowiniClient.Page page(int status, String body) {
        return new AutowiniClient.Page(status, "https://v2api.autowini.com/auth/web/sessions", body);
    }
}
