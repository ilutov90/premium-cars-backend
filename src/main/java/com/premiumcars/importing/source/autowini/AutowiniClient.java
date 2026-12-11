package com.premiumcars.importing.source.autowini;

import com.premiumcars.common.HttpCalls;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.importing.SourceBlockedException;
import com.premiumcars.config.AppProperties;
import com.premiumcars.importing.browser.PageRenderer.BrowserCookie;

/**
 * Logged-in HTTP session with autowini.com. Port of AutowiniScraper.login() from autowini_poster_parallel.py.
 * <p>
 * Autowini signs in through Keycloak (OAuth2 SSO on a separate auth host): start the flow on autowini, read the
 * Keycloak form (or {@code kcContext.loginAction}), post the credentials, follow the redirects back. The session
 * lives in this bean's cookie jar (memory only); it logs in lazily on the first import and again when a page
 * shows the login form. Credentials come from configuration ({@code AUTOWINI_USER} / {@code AUTOWINI_PASS}),
 * never from the database.
 */
@Component
public class AutowiniClient {

    private static final Logger log = LoggerFactory.getLogger(AutowiniClient.class);

    static final String LOGIN_URL = "https://www.autowini.com/loginProcess";
    static final String LOGIN_PAGE = "https://www.autowini.com/joinfree/login";
    static final String OAUTH_INIT = "https://www.autowini.com/oauth2/authorization/keycloak";
    /** autowini's API behind its pages (the mobile listing page reads the price from it). */
    static final String V2_API = "https://v2api.autowini.com";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern LOGIN_ACTION = Pattern.compile("\"loginAction\"\\s*:\\s*\"([^\"]+)\"");
    /** autowini's Keycloak (OpenID Connect) and the public client its pages use for v2api's Bearer token. */
    static final String KC = "https://k1wp8i-auth.tradewini.com/realms/wini/protocol/openid-connect";
    static final String KC_CLIENT = "autowini-web";
    static final String KC_REDIRECT = "https://www.autowini.com/silent-check-sso.html";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppProperties props;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http;
    /** The same cookie jar without following redirects: the silent check-SSO's code is in a Location header. */
    private final HttpClient noRedirect;
    private volatile boolean loggedIn;
    /** v2api's Bearer token and its refresh token (never logged). */
    private volatile String accessToken;
    private volatile String refreshToken;
    private volatile Instant accessExpires = Instant.EPOCH;
    /** After a failed try no new token is asked until then (no login on every listing while autowini refuses). */
    private volatile Instant noTokenUntil = Instant.EPOCH;
    static final Duration NO_TOKEN_PAUSE = Duration.ofMinutes(30);

    public AutowiniClient(AppProperties props) {
        this.props = props;
        this.http = HttpClient.newBuilder()
                .cookieHandler(cookies)
                // HTTP/1.1 like Python requests, which the site accepts; some CDN rules treat HTTP/2 clients differently
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .connectTimeout(Duration.ofSeconds(props.importer().timeoutSeconds()))
                .build();
        this.noRedirect = HttpClient.newBuilder()
                .cookieHandler(cookies)
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(props.importer().timeoutSeconds()))
                .build();
    }

    /**
     * A listing page as fetched.
     *
     * @param mobile true when the desktop page was refused (HTTP 403) and this is the mobile site's page, which
     *               has no price
     */
    public record Listing(String html, boolean mobile) {
    }

    /**
     * HTML of a listing page, logged in. Falls back to the mobile site when the desktop one answers 403. Not
     * synchronized: the import queue reads several autowini listings at once (only the login is one at a time).
     */
    public Listing fetchListing(String desktopUrl, String mobileUrl) {
        ensureLoggedIn();
        Page page = get(desktopUrl);
        log.info("autowini listing {}: HTTP {}", desktopUrl, page.status());
        boolean mobile = false;
        if (page.status() == 403 && mobileUrl != null) {
            page = get(mobileUrl);
            mobile = true;
            log.info("autowini mobile listing {}: HTTP {}", mobileUrl, page.status());
        }
        if (looksLikeLogin(page)) {
            log.info("autowini session expired, logging in again");
            relogin();
            page = get(desktopUrl);
            mobile = false;
        }
        if (SourceBlockedException.blocking(page.status())) {
            // the desktop and the mobile site both refused: autowini's bot protection, not this listing
            throw new SourceBlockedException(page.status(),
                    "autowini returned HTTP " + page.status() + " for " + desktopUrl);
        }
        if (page.status() != 200) {
            throw new BadRequestException("autowini returned HTTP " + page.status() + " for " + desktopUrl);
        }
        return new Listing(page.body(), mobile);
    }

    /**
     * A listing's price as autowini's pages show it, from the API the mobile page uses
     * ({@code GET /detail/v1/items/{id}} with the login's {@code token} cookie as Bearer token).
     *
     * @param bisPrice        the price shown to buyers ("FOB, Incheon"), USD
     * @param discountedPrice the price after an event discount, when autowini shows one; null otherwise
     */
    public record ApiPrices(BigDecimal bisPrice, BigDecimal discountedPrice) {
    }

    /**
     * The mobile page's script sends {@code Authorization: Bearer <cookie token>} only when that cookie exists (it
     * does not for this account: the API answers without it) and the selected country from {@code COUNTRY_INFO}.
     *
     * Not synchronized: the nightly price check asks for several listings at once (the client and its cookie jar
     * are thread-safe; only the login is one at a time).
     *
     * @return null when the API gives no price (refused, price hidden for the member, unexpected answer)
     */
    public ApiPrices itemPrices(String listingId) {
        ensureLoggedIn();
        HttpRequest.Builder request = base(V2_API + "/detail/v1/items/" + enc(listingId))
                .setHeader("Accept", "application/json")
                .header("Origin", "https://m.autowini.com")
                .header("Referer", "https://m.autowini.com/");
        String token = cookie("token");
        if (token != null) {
            request.header("Authorization", "Bearer " + (token.regionMatches(true, 0, "Bearer ", 0, 7)
                    ? token.substring(7) : token));
        }
        String country = countrySubCode(cookie("COUNTRY_INFO"));
        if (country != null) {
            request.header("wini-code-select-country", country);
        }
        Page page = send(request.GET().build());
        if (page.status() != 200) {
            log.info("autowini API item {}: HTTP {} (token: {}, country: {}): {}", listingId, page.status(),
                    token != null, country, snippet(page.body()));
            return null;
        }
        ApiPrices prices = parsePrices(page.body());
        log.info("autowini API item {}: HTTP 200 (token: {}, country: {}), price {}", listingId, token != null,
                country, prices == null ? "not shown" : "USD " + prices.bisPrice().toPlainString());
        return prices;
    }

    /**
     * autowini's own USD to EUR rate: its pages show euro prices as the USD price times this rate (their script
     * {@code currency-ui.js} asks {@code POST /exchanges/current-rate?from=USD&to=EUR}). It is not the ECB rate:
     * it is what autowini charges in euro, so a car's euro price is taken from it.
     *
     * @return null when autowini does not answer with a usable rate
     */
    public synchronized BigDecimal usdToEurRate() {
        HttpRequest request = base(V2_API + "/exchanges/current-rate?from=USD&to=EUR")
                .setHeader("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Origin", "https://www.autowini.com")
                .header("Referer", "https://www.autowini.com/")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        Page page;
        try {
            page = send(request);
        } catch (BadRequestException e) {
            log.info("autowini exchange rate: {}", e.getMessage());
            return null;
        }
        BigDecimal rate = page.status() == 200 ? parseRate(page.body()) : null;
        log.info("autowini exchange rate USD->EUR: HTTP {}, rate {}{}", page.status(), rate,
                rate == null ? " (answer: " + snippet(page.body()) + ")" : "");
        return rate;
    }

    /** {@code {"data": {"updateDate": "...", "rate": 0.9520, "ttl": 3600}}}; null unless a plausible rate. */
    static BigDecimal parseRate(String json) {
        try {
            JsonNode data = JSON.readTree(json).path("data");
            BigDecimal rate = positive(data.isNumber() || data.isTextual() ? data : data.path("rate"));
            // a USD -> EUR rate is around 0.8-1.0; anything far off is not this rate
            if (rate == null || rate.compareTo(new BigDecimal("0.5")) < 0 || rate.compareTo(new BigDecimal("1.5")) > 0) {
                return null;
            }
            return rate;
        } catch (IOException e) {
            return null;
        }
    }

    /** {@code {"country_code":"BG","country_subCode":"C0280",...}} -> C0280 (the cookie may be URL-encoded) */
    static String countrySubCode(String countryInfo) {
        if (countryInfo == null) {
            return null;
        }
        Matcher m = Pattern.compile("\\\\?\"country_subCode\\\\?\"\\s*:\\s*\\\\?\"([A-Za-z0-9]+)").matcher(countryInfo);
        return m.find() ? m.group(1) : null;
    }

    private static String snippet(String body) {
        String s = body == null ? "" : body.replaceAll("\\s+", " ").trim();
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    /** {@code {"data": {"prices": {"bisPrice": 16377, "isEventItem": false, "bisPriceWithDiscount": …}}}} */
    static ApiPrices parsePrices(String json) {
        try {
            JsonNode prices = JSON.readTree(json).path("data").path("prices");
            BigDecimal bis = positive(prices.path("bisPrice"));
            if (bis == null) {
                log.info("autowini API: no bisPrice (price fields: {}; answer: {})", fieldNames(prices), snippet(json));
                return null;
            }
            BigDecimal discounted = prices.path("isEventItem").asBoolean(false)
                    ? positive(prices.path("bisPriceWithDiscount"))
                    : null;
            return new ApiPrices(bis, discounted != null && discounted.compareTo(bis) < 0 ? discounted : null);
        } catch (IOException e) {
            log.info("autowini API: unreadable answer ({})", e.getMessage());
            return null;
        }
    }

    private static BigDecimal positive(JsonNode node) {
        if (node.isNumber()) {
            BigDecimal n = node.decimalValue();
            return n.signum() > 0 ? n : null;
        }
        if (node.isTextual()) {
            try {
                BigDecimal n = new BigDecimal(node.asText().replace(",", "").trim());
                return n.signum() > 0 ? n : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private String cookie(String name) {
        for (HttpCookie c : cookies.getCookieStore().getCookies()) {
            if (c.getName().equals(name) && c.getValue() != null && !c.getValue().isBlank()
                    && (c.getDomain() == null || c.getDomain().toLowerCase(Locale.ROOT).contains("autowini"))) {
                return java.net.URLDecoder.decode(c.getValue(), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /** Names only (no values), to see in the logs what the login left. */
    private List<String> cookieNames() {
        return cookies.getCookieStore().getCookies().stream().map(HttpCookie::getName).distinct().toList();
    }

    /**
     * The logged-in client, for downloading photos: imagebox.autowini.com wants the session cookies, like the
     * Python script, which downloads photos with the same requests.Session it logged in with.
     */
    public HttpClient sessionClient() {
        return http;
    }

    /** The session cookies, to carry the login into the headless browser. */
    public synchronized List<BrowserCookie> browserCookies() {
        List<BrowserCookie> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        var store = cookies.getCookieStore();
        for (URI uri : store.getURIs()) {
            for (HttpCookie c : store.get(uri)) {
                String domain = c.getDomain() != null ? c.getDomain() : uri.getHost();
                String path = c.getPath() != null ? c.getPath() : "/";
                if (domain != null && seen.add(c.getName() + "|" + domain + "|" + path)) {
                    out.add(new BrowserCookie(c.getName(), c.getValue(), domain, path));
                }
            }
        }
        return out;
    }

    /**
     * A listing's photos in autowini's order and how many it has.
     *
     * @param urls  the 1024 px photos ({@code largeUrl}, else {@code originalUrl}), by {@code seq}
     * @param total autowini's {@code totalImageCount} (at least {@code urls.size()})
     */
    public record ItemImages(List<String> urls, int total) {
    }

    /**
     * All photos of a listing. Since Dec 2026 the listing page carries only the first 5 for everybody; the rest come
     * from {@code GET v2api /detail/items/{id}/content} with a Keycloak access token of the {@code autowini-web}
     * client ({@link #accessToken()}); without one it gives the same 5. When it still gives fewer than its total, the
     * token is dropped and a new one asked once.
     *
     * @return null when the API does not answer with photos
     */
    public ItemImages itemImages(String listingId) {
        String token = accessToken();
        ItemImages images = contentImages(listingId, token);
        if (token != null && images != null && images.urls().size() < images.total()) {
            log.info("autowini content {}: {} of {} photos; asking a new token", listingId, images.urls().size(),
                    images.total());
            dropToken();
            ItemImages again = contentImages(listingId, accessToken());
            if (again != null && again.urls().size() > images.urls().size()) {
                images = again;
            }
        }
        return images;
    }

    private ItemImages contentImages(String listingId, String token) {
        HttpRequest.Builder request = base(V2_API + "/detail/items/" + enc(listingId) + "/content")
                .setHeader("Accept", "application/json")
                .header("wini-select-language", "en")
                .header("Origin", "https://www.autowini.com")
                .header("Referer", "https://www.autowini.com/");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        String country = countrySubCode(cookie("COUNTRY_INFO"));
        if (country != null) {
            request.header("wini-code-select-country", country);
        }
        Page page = send(request.GET().build());
        if (page.status() != 200) {
            log.info("autowini content {}: HTTP {}: {}", listingId, page.status(), snippet(page.body()));
            return null;
        }
        ItemImages images = parseItemImages(page.body());
        if (images == null) {
            log.info("autowini content {}: no photos in the answer: {}", listingId, snippet(page.body()));
        }
        return images;
    }

    /** {@code {"data": {"images": [{"largeUrl": …, "originalUrl": …, "seq": 0}, …], "totalImageCount": 27}}} */
    static ItemImages parseItemImages(String json) {
        try {
            JsonNode data = JSON.readTree(json).path("data");
            JsonNode list = data.path("images");
            if (!list.isArray()) {
                return null;
            }
            List<JsonNode> sorted = new ArrayList<>();
            list.forEach(sorted::add);
            sorted.sort(java.util.Comparator.comparingInt(n -> n.path("seq").asInt(Integer.MAX_VALUE)));
            List<String> urls = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (JsonNode n : sorted) {
                String url = text(n, "largeUrl");
                if (url == null) {
                    url = text(n, "originalUrl");
                }
                if (url == null) {
                    url = text(n, "mediumUrl");
                }
                if (url != null && seen.add(url)) {
                    urls.add(url);
                }
            }
            int total = Math.max(urls.size(), data.path("totalImageCount").asInt(0));
            return new ItemImages(List.copyOf(urls), total);
        } catch (IOException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        String v = node.path(field).asText(null);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /**
     * A Keycloak access token for v2api, as the pages' keycloak-js gets it: the kept one while it is valid, else by
     * its refresh token, else a silent check-SSO (authorization code + PKCE, {@code prompt=none}) on the login's SSO
     * cookies, else after logging in again. Null when none can be had (then v2api answers as to a visitor).
     */
    synchronized String accessToken() {
        ensureLoggedIn();
        if (accessToken != null && Instant.now().isBefore(accessExpires.minusSeconds(60))) {
            return accessToken;
        }
        if (refreshToken != null && tokenRequest(Map.of("grant_type", "refresh_token",
                "refresh_token", refreshToken, "client_id", KC_CLIENT))) {
            return accessToken;
        }
        if (Instant.now().isBefore(noTokenUntil)) {
            return null;
        }
        if (silentCode()) {
            return accessToken;
        }
        log.info("autowini: no access token from the SSO session, logging in again");
        relogin();
        if (silentCode()) {
            return accessToken;
        }
        noTokenUntil = Instant.now().plus(NO_TOKEN_PAUSE);
        log.warn("autowini: no access token after a new login; only the pages' first photos until {}", noTokenUntil);
        return null;
    }

    private synchronized void dropToken() {
        accessToken = null;
        accessExpires = Instant.EPOCH;
    }

    private boolean silentCode() {
        String verifier = base64Url(randomBytes(48));
        String challenge;
        try {
            challenge = base64Url(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        String state = UUID.randomUUID().toString();
        Map<String, String> query = new LinkedHashMap<>();
        query.put("client_id", KC_CLIENT);
        query.put("redirect_uri", KC_REDIRECT);
        query.put("state", state);
        query.put("response_mode", "fragment");
        query.put("response_type", "code");
        query.put("scope", "openid");
        query.put("nonce", UUID.randomUUID().toString());
        query.put("prompt", "none");
        query.put("code_challenge", challenge);
        query.put("code_challenge_method", "S256");
        String location;
        int status;
        try {
            HttpResponse<Void> r = HttpCalls.send(noRedirect, base(KC + "/auth?" + form(query)).GET().build(),
                    HttpResponse.BodyHandlers.discarding(), Duration.ofSeconds(3L * props.importer().timeoutSeconds()));
            status = r.statusCode();
            location = r.headers().firstValue("Location").orElse("");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException e) {
            log.info("autowini token: the SSO check failed: {}", e.getMessage());
            return false;
        }
        Map<String, String> fragment = fragment(location);
        String code = fragment.get("code");
        if (!state.equals(fragment.get("state")) || code == null) {
            log.info("autowini token: no code (HTTP {}, error {})", status, fragment.get("error"));
            return false;
        }
        Map<String, String> exchange = new LinkedHashMap<>();
        exchange.put("grant_type", "authorization_code");
        exchange.put("code", code);
        exchange.put("client_id", KC_CLIENT);
        exchange.put("redirect_uri", KC_REDIRECT);
        exchange.put("code_verifier", verifier);
        return tokenRequest(exchange);
    }

    /** POST …/token; keeps the access token, its expiry and the refresh token. Logs the status only. */
    private boolean tokenRequest(Map<String, String> payload) {
        Page page;
        try {
            page = post(KC + "/token", payload, Map.of("Origin", "https://www.autowini.com",
                    "Referer", "https://www.autowini.com/"));
        } catch (BadRequestException e) {
            log.info("autowini token ({}): {}", payload.get("grant_type"), e.getMessage());
            return false;
        }
        Tokens t = page.status() == 200 ? parseTokens(page.body()) : null;
        if (t == null) {
            log.info("autowini token ({}): HTTP {}", payload.get("grant_type"), page.status());
            if ("refresh_token".equals(payload.get("grant_type"))) {
                refreshToken = null;
            }
            return false;
        }
        accessToken = t.access();
        accessExpires = Instant.now().plusSeconds(t.expiresIn());
        if (t.refresh() != null) {
            refreshToken = t.refresh();
        }
        log.info("autowini token ({}): HTTP 200, valid {} s", payload.get("grant_type"), t.expiresIn());
        return true;
    }

    record Tokens(String access, String refresh, long expiresIn) {
    }

    /** {@code {"access_token": …, "expires_in": 3600, "refresh_token": …}}; null without an access token. */
    static Tokens parseTokens(String json) {
        try {
            JsonNode n = JSON.readTree(json);
            String access = text(n, "access_token");
            if (access == null) {
                return null;
            }
            long expires = n.path("expires_in").asLong(300);
            return new Tokens(access, text(n, "refresh_token"), expires > 0 ? expires : 300);
        } catch (IOException e) {
            return null;
        }
    }

    /** The parameters after '#' in a redirect ({@code …/silent-check-sso.html#state=…&code=…}). */
    static Map<String, String> fragment(String location) {
        Map<String, String> out = new LinkedHashMap<>();
        int hash = location == null ? -1 : location.indexOf('#');
        if (hash < 0) {
            return out;
        }
        for (String part : location.substring(hash + 1).split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                out.put(java.net.URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8),
                        java.net.URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    private static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String form(Map<String, String> params) {
        return params.entrySet().stream().map(e -> enc(e.getKey()) + "=" + enc(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    // ---------------------------------------------------------------- login

    /** Logs in again once for the lanes that found the session expired at the same time. */
    private synchronized void relogin() {
        loggedIn = false;
        accessToken = null;
        refreshToken = null;
        accessExpires = Instant.EPOCH;
        ensureLoggedIn();
    }

    private synchronized void ensureLoggedIn() {
        if (loggedIn) {
            return;
        }
        var cfg = props.importer().autowini();
        if (cfg.username() == null || cfg.username().isBlank() || cfg.password() == null || cfg.password().isBlank()) {
            throw new BadRequestException("autowini login is not configured: set AUTOWINI_USER and AUTOWINI_PASS "
                    + "(environment variables or the backend's .env file)");
        }
        login(cfg.username(), cfg.password());
        loggedIn = true;
    }

    void login(String username, String password) {
        Page kc = keycloakLoginPage();
        if (kc == null) {
            throw new BadRequestException("autowini: could not reach the Keycloak login page");
        }
        Document doc = Jsoup.parse(kc.body(), kc.url());
        Element form = doc.selectFirst("form#kc-form-login");
        if (form == null) {
            form = doc.select("form").stream().filter(f -> f.selectFirst("input[name=password]") != null)
                    .findFirst().orElse(null);
        }
        String action = form != null && !form.attr("action").isBlank() ? form.attr("action").replace("&amp;", "&") : null;
        if (action == null) {
            Matcher m = LOGIN_ACTION.matcher(kc.body());
            if (m.find()) {
                action = m.group(1).replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&");
            }
        }
        if (action == null) {
            throw new BadRequestException("autowini: login form not found on " + kc.url());
        }

        Map<String, String> payload = new LinkedHashMap<>();
        if (form != null) {
            for (Element input : form.select("input[name]")) {
                payload.put(input.attr("name"), input.attr("value"));
            }
        }
        payload.put("username", username);
        payload.put("password", password);
        payload.putIfAbsent("credentialId", "");

        URI actionUri = URI.create(kc.url()).resolve(action);
        Page result = post(actionUri.toString(), payload, Map.of(
                "Origin", actionUri.getScheme() + "://" + actionUri.getHost(),
                "Referer", kc.url()));

        String finalHost = URI.create(result.url()).getHost().toLowerCase(Locale.ROOT);
        boolean onAutowini = finalHost.contains("autowini.com");
        boolean onAuthHost = finalHost.contains("tradewini.com") || finalHost.contains("auth");
        if (onAutowini && !onAuthHost && !result.body().contains("kc-form-login")) {
            log.info("Logged in to autowini as {}", username);
            return;
        }
        String low = result.body().toLowerCase(Locale.ROOT);
        if (low.contains("captcha")) {
            throw new BadRequestException("autowini login needs a CAPTCHA; automatic login is not possible right now");
        }
        if (low.contains("invalid") || low.contains("incorrect") || low.contains("credential")) {
            throw new BadRequestException("autowini rejected the username or password (check AUTOWINI_USER / AUTOWINI_PASS)");
        }
        throw new BadRequestException("autowini login failed (ended on " + result.url() + ", HTTP " + result.status() + ")");
    }

    /** Starts the SSO flow from several entry points; returns the first Keycloak login page reached. */
    private Page keycloakLoginPage() {
        Map<String, String> empty = Map.of("username", "", "password", "", "i_sRememberId", "Y", "i_sRedirect", "");
        Page[] attempts = new Page[4];
        for (int i = 0; i < attempts.length; i++) {
            try {
                Page p = switch (i) {
                    case 0 -> post(LOGIN_URL, empty, Map.of());
                    case 1 -> get(OAUTH_INIT);
                    case 2 -> get(LOGIN_PAGE);
                    default -> get(LOGIN_URL);
                };
                if (p.status() == 200 && looksLikeKeycloak(p)) {
                    return p;
                }
            } catch (BadRequestException e) {
                log.debug("autowini login entry point {} failed: {}", i, e.getMessage());
            }
        }
        return null;
    }

    static boolean looksLikeKeycloak(Page p) {
        String host = URI.create(p.url()).getHost();
        String body = p.body();
        return p.url().contains("openid-connect/auth") || body.contains("login-actions")
                || body.contains("kc-form-login") || body.contains("kcContext")
                || body.contains("name=\"password\"") || body.contains("loginAction")
                || (host != null && host.contains("-auth."));
    }

    private static boolean looksLikeLogin(Page p) {
        return p.status() == 200 && (p.body().contains("kc-form-login") || p.url().contains("openid-connect/auth"));
    }

    // ---------------------------------------------------------------- HTTP

    record Page(int status, String url, String body) {
    }

    Page get(String url) {
        return send(base(url).GET().build());
    }

    private Page post(String url, Map<String, String> form, Map<String, String> headers) {
        String body = form(form);
        HttpRequest.Builder b = base(url)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(b::header);
        return send(b.build());
    }

    private HttpRequest.Builder base(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(props.importer().timeoutSeconds()))
                // The same headers as Python requests in the posting script, which autowini lets through.
                // With browser-like Accept headers and no Accept-Encoding it answered 403.
                .header("User-Agent", props.importer().userAgent())
                .header("Accept-Encoding", "gzip, deflate")
                .header("Accept", "*/*");
    }

    private Page send(HttpRequest request) {
        try {
            HttpResponse<byte[]> r = HttpCalls.send(http, request, HttpResponse.BodyHandlers.ofByteArray(),
                    Duration.ofSeconds(3L * props.importer().timeoutSeconds()));
            String encoding = r.headers().firstValue("Content-Encoding").orElse("");
            return new Page(r.statusCode(), r.uri().toString(),
                    new String(decode(r.body(), encoding), StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadRequestException("autowini request interrupted", e);
        } catch (IOException e) {
            throw new BadRequestException("Could not reach autowini: " + e.getMessage(), e);
        }
    }

    /** Undoes gzip/deflate, which we accept like Python requests does. */
    static byte[] decode(byte[] body, String contentEncoding) throws IOException {
        String enc = contentEncoding.toLowerCase(Locale.ROOT).trim();
        if (body.length == 0 || enc.isEmpty() || enc.equals("identity")) {
            return body;
        }
        if (enc.contains("gzip")) {
            try (var in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                return in.readAllBytes();
            }
        }
        if (enc.contains("deflate")) {
            try (var in = new InflaterInputStream(new ByteArrayInputStream(body))) {
                return in.readAllBytes();
            } catch (ZipException e) {
                // some servers send raw deflate without the zlib header
                try (var in = new InflaterInputStream(new ByteArrayInputStream(body), new Inflater(true))) {
                    return in.readAllBytes();
                }
            }
        }
        return body;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
