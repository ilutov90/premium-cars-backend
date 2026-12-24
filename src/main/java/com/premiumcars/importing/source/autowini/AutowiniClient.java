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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.importing.SourceBlockedException;
import com.premiumcars.config.AppProperties;
import com.premiumcars.importing.browser.BrowserFetch;
import com.premiumcars.importing.browser.PageRenderer.BrowserCookie;

/**
 * HTTP client of autowini.com. Listing pages, prices and the euro rate are read signed out, as any visitor sees them;
 * only a listing's photos after the first 5 need a member's session ({@link #itemImages}).
 * <p>
 * Since 23 Dec 2026 autowini signs in on its own page ({@code /members/sign-in}, no Keycloak any more): JSON
 * {@code POST v2api /auth/web/sessions}, whose answer sets the session cookies, renewed by {@code …/refresh}. The
 * session lives in this bean's cookie jar (memory only). When autowini's bot protection refuses the plain request, the
 * sign-in and the requests that need it are made by the browser on autowini's own page ({@link BrowserFetch}; used
 * with autowini's permission, arranged by the owner). A failed sign-in is not repeated for a while, so a wrong
 * password never locks the account. Credentials come from configuration ({@code AUTOWINI_USER} /
 * {@code AUTOWINI_PASS}); they, the cookies and the answers of the sign-in are never logged.
 */
@Component
public class AutowiniClient {

    private static final Logger log = LoggerFactory.getLogger(AutowiniClient.class);

    static final String SIGN_IN_PAGE = "https://www.autowini.com/members/sign-in";
    /** autowini's API behind its pages. */
    static final String V2_API = "https://v2api.autowini.com";
    private static final String SESSIONS = "/auth/web/sessions";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** At least this long between two refreshes of the session. */
    static final Duration REFRESH_GAP = Duration.ofMinutes(2);
    /** A session that ended is replaced by a new sign-in at most this often. */
    static final Duration SIGN_IN_GAP = Duration.ofMinutes(5);
    /** A session that works but shows too few photos (autowini's own count may be wrong) is replaced this often. */
    static final Duration DOUBT_GAP = Duration.ofMinutes(30);

    /** Why the last sign-in failed; the admin panel words it. */
    public enum Problem {
        NOT_CONFIGURED(Duration.ofHours(1)),
        WRONG_PASSWORD(Duration.ofHours(6)),
        PASSWORD_CHANGE(Duration.ofHours(6)),
        TOO_MANY_ATTEMPTS(Duration.ofHours(2)),
        REFUSED(Duration.ofHours(1)),
        FAILED(Duration.ofMinutes(30));

        final Duration pause;

        Problem(Duration pause) {
            this.pause = pause;
        }
    }

    /**
     * The last sign-in.
     *
     * @param at      when it was made
     * @param problem null when it worked
     * @param retryAt a failed one is not repeated before this
     * @param browser it was made by the browser
     */
    public record SignIn(Instant at, Problem problem, Instant retryAt, boolean browser) {
    }

    private final AppProperties props;
    private final BrowserFetch browser;
    private final String api;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http;
    private volatile boolean signedIn;
    /** The session is in the browser, not in this client's cookie jar. */
    private volatile boolean viaBrowser;
    /** Grows with every new or refreshed session, so lanes that found the same one ended renew it once. */
    private volatile int generation;
    private volatile Instant signedInAt = Instant.EPOCH;
    private volatile Instant refreshedAt = Instant.EPOCH;
    private volatile SignIn lastSignIn;

    @Autowired
    public AutowiniClient(AppProperties props, BrowserFetch browser) {
        this(props, browser, V2_API);
    }

    AutowiniClient(AppProperties props, BrowserFetch browser, String api) {
        this.props = props;
        this.browser = browser;
        this.api = api;
        this.http = HttpClient.newBuilder()
                .cookieHandler(cookies)
                // HTTP/1.1 like Python requests, which the site accepts; some CDN rules treat HTTP/2 clients differently
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.ALWAYS)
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
     * HTML of a listing page, as a visitor sees it. Falls back to the mobile site when the desktop one answers 403;
     * signs in only when autowini asks for it. Not synchronized: the import queue reads several autowini listings at
     * once (only the sign-in is one at a time).
     */
    public Listing fetchListing(String desktopUrl, String mobileUrl) {
        Page page = get(desktopUrl);
        log.info("autowini listing {}: HTTP {}", desktopUrl, page.status());
        boolean mobile = false;
        if (page.status() == 403 && mobileUrl != null) {
            page = get(mobileUrl);
            mobile = true;
            log.info("autowini mobile listing {}: HTTP {}", mobileUrl, page.status());
        }
        if (asksToSignIn(page)) {
            log.info("autowini shows {} to members only, signing in", desktopUrl);
            page = signIn() ? asMember(desktopUrl) : page;
            mobile = false;
            if (page == null || asksToSignIn(page)) {
                throw new BadRequestException("autowini shows this listing to signed-in members only, and the sign-in"
                        + " did not work: " + desktopUrl);
            }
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
     * ({@code GET /detail/v1/items/{id}}).
     *
     * @param bisPrice        the price shown to buyers ("FOB, Incheon"), USD
     * @param discountedPrice the price after an event discount, when autowini shows one; null otherwise
     */
    public record ApiPrices(BigDecimal bisPrice, BigDecimal discountedPrice) {
    }

    /**
     * Signed out: autowini shows the price to visitors. When it hides one, it is asked once more as a member.
     *
     * Not synchronized: the nightly price check asks for several listings at once (the client and its cookie jar
     * are thread-safe; only the sign-in is one at a time).
     *
     * @return null when the API gives no price (refused, price hidden, unexpected answer)
     */
    public ApiPrices itemPrices(String listingId) {
        String url = api + "/detail/v1/items/" + enc(listingId);
        boolean asMember = signedIn;
        Page page = visitorOrMember(url, "https://m.autowini.com");
        ApiPrices prices = prices(listingId, page);
        if (prices == null && page.status() == 200 && !asMember && signIn()) {
            Page again = asMember(url);
            prices = again == null ? null : prices(listingId, again);
        }
        return prices;
    }

    /**
     * What autowini answers this server for one listing's price, asked in one way.
     *
     * @param status    HTTP status; null when the request could not be made
     * @param login     autowini saw a signed-in member ({@code isLogin})
     * @param country   the country autowini takes this server's address for
     * @param bisPrice  USD, with {@code discount} already taken off
     * @param discount  {@code externalCompanyDiscount}, USD
     * @param quotation {@code itemPrice} of {@code /items/{id}/quotation}, the price its page shows, USD
     */
    public record PriceAnswer(Integer status, Boolean login, String country, BigDecimal bisPrice, BigDecimal discount,
                              Integer quotationStatus, BigDecimal quotation) {
    }

    /** @param signIn the member's sign-in used, null when there was none */
    public record PriceCheck(String listingId, PriceAnswer visitor, PriceAnswer member, SignIn signIn) {
    }

    /** One listing's price as a visitor and as a member, to see whether a sign-in brings the discount. */
    public PriceCheck priceCheck(String listingId) {
        String price = api + "/detail/v1/items/" + enc(listingId);
        String quotation = api + "/items/" + enc(listingId) + "/quotation";
        PriceAnswer visitor;
        try (HttpClient signedOut = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(props.importer().timeoutSeconds())).build()) {
            visitor = answer(price, quotation, url -> send(signedOut, apiGet(url, "https://www.autowini.com")));
        }
        PriceAnswer member = signIn() ? answer(price, quotation, this::asMember) : null;
        return new PriceCheck(listingId, visitor, member, lastSignIn);
    }

    private static PriceAnswer answer(String priceUrl, String quotationUrl, java.util.function.Function<String, Page> ask) {
        Page price = ask(ask, priceUrl);
        Page quotation = ask(ask, quotationUrl);
        JsonNode data = data(price);
        return new PriceAnswer(price == null ? null : price.status(),
                data.path("isLogin").isBoolean() ? data.path("isLogin").asBoolean() : null,
                data.path("ipCountryName").asText(null), positive(data.path("prices").path("bisPrice")),
                data.path("prices").path("externalCompanyDiscount").isNumber()
                        ? data.path("prices").path("externalCompanyDiscount").decimalValue() : null,
                quotation == null ? null : quotation.status(), positive(data(quotation).path("itemPrice")));
    }

    private static Page ask(java.util.function.Function<String, Page> ask, String url) {
        try {
            return ask.apply(url);
        } catch (BadRequestException e) {
            log.info("autowini price check: {}", e.getMessage());
            return null;
        }
    }

    private static JsonNode data(Page page) {
        try {
            return JSON.readTree(page == null || page.status() != 200 ? "{}" : page.body()).path("data");
        } catch (IOException e) {
            return JSON.createObjectNode();
        }
    }

    private ApiPrices prices(String listingId, Page page) {
        if (page.status() != 200) {
            log.info("autowini API item {}: HTTP {}: {}", listingId, page.status(), snippet(page.body()));
            return null;
        }
        ApiPrices prices = parsePrices(page.body());
        log.info("autowini API item {}: HTTP 200, price {}", listingId,
                prices == null ? "not shown" : "USD " + prices.bisPrice().toPlainString());
        return prices;
    }

    /** A GET of autowini's API with whatever session the cookie jar has; one that ended is renewed or forgotten. */
    private Page visitorOrMember(String url, String origin) {
        int seen = generation;
        Page page = send(apiGet(url, origin));
        if (page.status() == 401) {
            if (!signedIn || viaBrowser || !renew(seen)) {
                forgetSession(seen);
            }
            page = send(apiGet(url, origin));
            if (page.status() == 401) {
                // renewed, and still not taken
                forgetSession(generation);
                page = send(apiGet(url, origin));
            }
        }
        return page;
    }

    private HttpRequest apiGet(String url, String origin) {
        HttpRequest.Builder request = base(url)
                .setHeader("Accept", "application/json")
                .header("wini-select-language", "en")
                .header("Origin", origin)
                .header("Referer", origin + "/");
        String country = countrySubCode(cookie("COUNTRY_INFO"));
        if (country != null) {
            request.header("wini-code-select-country", country);
        }
        return request.GET().build();
    }

    /** A GET with the member's session, wherever it is; null when the browser could not make it. */
    private Page asMember(String url) {
        if (!viaBrowser) {
            return url.startsWith(api) ? visitorOrMember(url, "https://www.autowini.com") : get(url);
        }
        return inBrowser("GET", url, null, Map.of("Accept", "application/json, text/html"));
    }

    private Page inBrowser(String method, String url, String body, Map<String, String> headers) {
        try {
            BrowserFetch.Answer a = browser.fetch(SIGN_IN_PAGE, method, url, body, headers);
            return new Page(a.status(), url, a.body() == null ? "" : a.body());
        } catch (IllegalStateException e) {
            log.info("autowini in the browser: {}", e.getMessage());
            return null;
        }
    }

    /**
     * autowini's own USD to EUR rate: its pages show euro prices as the USD price times this rate (their script
     * {@code currency-ui.js} asks {@code POST /exchanges/current-rate?from=USD&to=EUR}). It is not the ECB rate:
     * it is what autowini charges in euro, so a car's euro price is taken from it.
     *
     * @return null when autowini does not answer with a usable rate
     */
    public synchronized BigDecimal usdToEurRate() {
        HttpRequest request = base(api + "/exchanges/current-rate?from=USD&to=EUR")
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
            BigDecimal partner = positive(prices.path("externalCompanyDiscount"));
            if (partner != null) {
                // already taken off bisPrice, but autowini applies it only for some of the addresses that ask
                log.info("autowini API: bisPrice USD {} is after a discount of USD {}", bis.toPlainString(),
                        partner.toPlainString());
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

    /**
     * This client with its cookies, for downloading photos (imagebox.autowini.com wants the cookies of the pages).
     */
    public HttpClient sessionClient() {
        return http;
    }

    /** The cookies, to carry them into the headless browser that loads photos. */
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
     * All photos of a listing. autowini shows visitors the first 5 only (since Dec 2026); the rest come from
     * {@code GET v2api /detail/items/{id}/content} with a member's session. When a session still shows fewer than
     * autowini's total, it is renewed and asked again; when there is none, the first 5 are what this gives.
     *
     * @return null when the API does not answer with photos
     * @throws SourceBlockedException when autowini refuses the server and no photos were read
     */
    public ItemImages itemImages(String listingId) {
        String url = api + "/detail/items/" + enc(listingId) + "/content";
        ItemImages best = null;
        Page last = null;
        for (int round = 0; round < 3; round++) {
            boolean member = signIn();
            int seen = generation;
            Page page = member ? asMember(url) : visitorOrMember(url, "https://www.autowini.com");
            if (member && !viaBrowser && page != null && refused(page) && toBrowser(seen)) {
                continue;
            }
            last = page;
            ItemImages images = photos(listingId, page);
            if (images != null && (best == null || images.urls().size() > best.urls().size())) {
                best = images;
            }
            if (!member || images != null && images.urls().size() >= images.total() || !renew(seen)) {
                break;
            }
        }
        if (best == null && last != null && SourceBlockedException.blocking(last.status())) {
            throw new SourceBlockedException(last.status(),
                    "autowini returned HTTP " + last.status() + " for the photos of " + listingId);
        }
        return best;
    }

    private static ItemImages photos(String listingId, Page page) {
        if (page == null || page.status() != 200) {
            log.info("autowini content {}: {}", listingId, page == null ? "no answer" : "HTTP " + page.status());
            return null;
        }
        ItemImages images = parseItemImages(page.body());
        log.info("autowini content {}: {}", listingId, images == null ? "no photos in the answer"
                : images.urls().size() + " of " + images.total() + " photos");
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

    // ---------------------------------------------------------------- session

    /** The last sign-in since the start; null when none was needed. */
    public SignIn lastSignIn() {
        return lastSignIn;
    }

    /** A member's session, signing in when there is none; false when that does not work now (never throws). */
    public synchronized boolean signIn() {
        if (signedIn) {
            return true;
        }
        SignIn last = lastSignIn;
        if (last != null && last.problem() != null && Instant.now().isBefore(last.retryAt())
                || Instant.now().isBefore(signedInAt.plus(SIGN_IN_GAP))) {
            return false;
        }
        var cfg = props.importer().autowini();
        if (cfg == null || cfg.username() == null || cfg.username().isBlank() || cfg.password() == null
                || cfg.password().isBlank()) {
            return signedIn(Problem.NOT_CONFIGURED, false);
        }
        String credentials = JSON.createObjectNode().put("username", cfg.username()).put("password", cfg.password())
                .put("rememberMe", true).toString();
        Page plain = viaBrowser ? null : session("", credentials, false);
        Problem problem = problem(plain);
        boolean inBrowser = false;
        if ((plain == null || problem == Problem.REFUSED) && browser.enabled()) {
            log.info("autowini does not take the plain sign-in, signing in with the browser");
            inBrowser = true;
            problem = problem(session("", credentials, true));
        }
        return signedIn(problem, inBrowser);
    }

    private boolean signedIn(Problem problem, boolean inBrowser) {
        Instant now = Instant.now();
        lastSignIn = new SignIn(now, problem, problem == null ? null : now.plus(problem.pause), inBrowser);
        if (problem != null) {
            log.warn("autowini sign-in failed ({}{}): only the first photos of a listing until {}", problem,
                    inBrowser ? ", in the browser" : "", lastSignIn.retryAt());
            viaBrowser = false; // the next try starts with the plain request again
            return false;
        }
        log.info("Signed in to autowini{}", inBrowser ? " in the browser" : "");
        signedIn = true;
        viaBrowser = inBrowser;
        signedInAt = now;
        refreshedAt = now;
        generation++;
        return true;
    }

    /**
     * Renews the session that {@code seen} was the generation of: refreshed as the site's own pages do, else a new
     * sign-in, each at most every so often.
     *
     * @return true when there is another session than the caller's to ask with
     */
    private synchronized boolean renew(int seen) {
        if (generation != seen) {
            return signedIn;
        }
        Instant now = Instant.now();
        boolean ended = false;
        if (now.isAfter(refreshedAt.plus(REFRESH_GAP))) {
            refreshedAt = now;
            Page page = session("/refresh", null, viaBrowser);
            if (problem(page) == null) {
                generation++;
                return true;
            }
            ended = page != null && page.status() == 401;
        }
        if (now.isBefore(signedInAt.plus(ended ? SIGN_IN_GAP : DOUBT_GAP))) {
            return false;
        }
        signedIn = false;
        return signIn();
    }

    /** The plain client is refused although signed in: the session moves to the browser. */
    private synchronized boolean toBrowser(int seen) {
        if (generation != seen) {
            return signedIn;
        }
        if (!browser.enabled()) {
            return false;
        }
        // the plain client goes on as a visitor: prices are read without the session
        cookies.getCookieStore().removeAll();
        signedIn = false;
        viaBrowser = true;
        signedInAt = Instant.EPOCH;
        return signIn();
    }

    /** The cookies of a session autowini no longer takes go, so that it answers as to a visitor. */
    private synchronized void forgetSession(int seen) {
        if (generation != seen) {
            return;
        }
        cookies.getCookieStore().removeAll();
        if (viaBrowser) {
            return; // the browser's session is another one
        }
        signedIn = false;
        generation++;
    }

    /** A request to autowini's session API; null when there was no answer. */
    private Page session(String path, String json, boolean inBrowser) {
        String url = api + SESSIONS + path;
        if (inBrowser) {
            Map<String, String> headers = json == null
                    ? Map.of("Accept", "application/json", "X-AW-Request", "1")
                    : Map.of("Accept", "application/json", "X-AW-Request", "1", "Content-Type", "application/json");
            return inBrowser("POST", url, json, headers);
        }
        HttpRequest.Builder request = base(url)
                .setHeader("Accept", "application/json")
                .header("X-AW-Request", "1")
                .header("Origin", "https://www.autowini.com")
                .header("Referer", SIGN_IN_PAGE);
        if (json != null) {
            request.header("Content-Type", "application/json");
        }
        try {
            return send(request.POST(json == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json)).build());
        } catch (BadRequestException e) {
            log.info("autowini session: {}", e.getMessage());
            return null;
        }
    }

    /** What a session answer says; null = it worked. */
    static Problem problem(Page page) {
        if (page == null) {
            return Problem.FAILED;
        }
        if (page.status() == 401) {
            return Problem.WRONG_PASSWORD;
        }
        if (page.status() == 429) {
            return Problem.TOO_MANY_ATTEMPTS;
        }
        if (page.status() == 403 && page.body().contains("PASSWORD_CHANGE_REQUIRED")) {
            return Problem.PASSWORD_CHANGE;
        }
        if (refused(page)) {
            return Problem.REFUSED;
        }
        return page.status() / 100 == 2 ? null : Problem.FAILED;
    }

    /** The bot protection's answer: HTTP 403, or a page where the API gives JSON. */
    private static boolean refused(Page page) {
        return page.status() == 403 || page.body().stripLeading().startsWith("<");
    }

    /** autowini sent us to its sign-in page instead. */
    static boolean asksToSignIn(Page p) {
        return p.status() == 200 && p.url().contains("/members/sign-in");
    }

    // ---------------------------------------------------------------- HTTP

    record Page(int status, String url, String body) {
    }

    Page get(String url) {
        return send(base(url).GET().build());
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
        return send(http, request);
    }

    private Page send(HttpClient client, HttpRequest request) {
        try {
            HttpResponse<byte[]> r = HttpCalls.send(client, request, HttpResponse.BodyHandlers.ofByteArray(),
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
