package com.premiumcars.importing.browser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.options.WaitUntilState;
import com.premiumcars.config.AppProperties;

/**
 * Headless Chromium through Playwright for Java. The browser is downloaded automatically on first use
 * (about 150 MB into the user's ms-playwright cache) and started per call, so nothing runs while idle.
 * Calls are serialized: one browser at a time.
 */
@Component
public class PlaywrightPageRenderer implements PageRenderer, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(PlaywrightPageRenderer.class);

    /** Adds one tiny <img> per URL, so the browser requests each photo exactly as it would for the page. */
    private static final String ADD_IMAGES_JS = """
            urls => urls.forEach(u => {
              const img = document.createElement('img');
              img.loading = 'eager';
              img.src = u;
              img.style.cssText = 'width:1px;height:1px';
              (document.body || document.documentElement).appendChild(img);
            })""";

    /** Scrolls to the bottom in steps, so lazy galleries load their photos. */
    private static final String SCROLL_JS = """
            async () => {
              for (let y = 0; y < document.body.scrollHeight; y += 700) {
                window.scrollTo(0, y);
                await new Promise(r => setTimeout(r, 150));
              }
              window.scrollTo(0, 0);
            }""";

    /** All image URLs in the DOM: img src, srcset, data-src and CSS backgrounds. */
    private static final String DOM_IMAGES_JS = """
            () => {
              const out = [];
              document.querySelectorAll('img').forEach(i => {
                if (i.currentSrc || i.src) out.push(i.currentSrc || i.src);
                if (i.dataset && i.dataset.src) out.push(new URL(i.dataset.src, location.href).href);
              });
              document.querySelectorAll('[style*="background"]').forEach(e => {
                const m = /url\\(["']?([^"')]+)/.exec(e.getAttribute('style'));
                if (m) out.push(new URL(m[1], location.href).href);
              });
              return out;
            }""";

    private final AppProperties props;
    /** For {@link #renderWhen} (pages behind a bot check): the same browser as the sites' APIs (BrowserFetch). */
    private final boolean checkHeadless;
    private final String checkChannel;

    public PlaywrightPageRenderer(AppProperties props) {
        this(props, true, "");
    }

    @Autowired
    public PlaywrightPageRenderer(AppProperties props,
                                  @Value("${app.importer.browser.fetch-headless:true}") boolean checkHeadless,
                                  @Value("${app.importer.browser.fetch-channel:}") String checkChannel) {
        this.props = props;
        this.checkHeadless = checkHeadless;
        this.checkChannel = checkChannel == null ? "" : checkChannel.trim();
    }

    /**
     * Chrome's switches that tell a page the browser is driven by a program (navigator.webdriver, the "controlled by
     * automated test software" bar). guazi agreed (Dec 2026, with the owner) that its listings may be opened by a
     * browser that looks like a visitor's: its WAF keeps an automated browser on a blank page.
     */
    static final List<String> VISITOR_ARGS = List.of("--disable-blink-features=AutomationControlled");
    static final List<String> AUTOMATION_DEFAULTS = List.of("--enable-automation");

    /**
     * The bundled full Chromium. Without a channel, Playwright's headless launch is its "headless shell", a reduced
     * build that bot checks tell from a visitor's browser (guazi's WAF passed it for one listing, then showed its
     * "Security Verification", Dec 2026, while Chrome in a window on the laptop went on); the full build runs Chrome's
     * own headless mode.
     */
    static final String FULL_CHROMIUM = "chromium";

    /**
     * The browser for a page behind a bot check: the installed browser of the channel (e.g. "chrome") when set and
     * present, else the bundled full Chromium ({@link #FULL_CHROMIUM}); in a window unless headless (an admin's
     * laptop, profile worker); without the switches that mark it as automated ({@link #VISITOR_ARGS}).
     */
    private Browser launchForCheck(Playwright playwright) {
        String channel = checkChannel.isEmpty() ? FULL_CHROMIUM : checkChannel;
        try {
            return playwright.chromium().launch(visitorOptions().setChannel(channel));
        } catch (PlaywrightException e) {
            log.warn("Browser channel '{}' did not start ({}); using Playwright's default Chromium", channel,
                    e.getMessage().lines().findFirst().orElse(""));
        }
        return playwright.chromium().launch(visitorOptions());
    }

    private BrowserType.LaunchOptions visitorOptions() {
        return new BrowserType.LaunchOptions().setHeadless(checkHeadless).setArgs(VISITOR_ARGS)
                .setIgnoreDefaultArgs(AUTOMATION_DEFAULTS);
    }

    /**
     * The browser's own user agent, only without "Headless" when headless; null in a window (nothing to change).
     * Never a fixed one: a user agent that names another version than the browser shows everywhere else is what bot
     * checks (guazi's WAF, autowini's Akamai) refuse.
     */
    static String ownAgent(Browser browser, boolean headless) {
        if (!headless) {
            return null;
        }
        Page probe = browser.newPage();
        try {
            return String.valueOf(probe.evaluate("() => navigator.userAgent")).replace("HeadlessChrome", "Chrome");
        } finally {
            probe.close();
        }
    }

    @Override
    public boolean enabled() {
        return props.importer().browser().enabled();
    }

    @Override
    public synchronized BrowserImages loadImages(String pageUrl, List<List<String>> candidates,
                                                 List<BrowserCookie> cookies, Pattern pageImageFilter) {
        if (!enabled()) {
            return BrowserImages.NONE;
        }
        double timeoutMs = props.importer().browser().timeoutSeconds() * 1000.0;
        long started = System.currentTimeMillis();
        Map<Integer, byte[]> got = new HashMap<>();
        List<CapturedImage> pageImages = new ArrayList<>();
        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
            BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                    .setUserAgent(props.importer().userAgent())
                    .setLocale("en-US"));
            if (!cookies.isEmpty()) {
                context.addCookies(cookies.stream()
                        .map(c -> new Cookie(c.name(), c.value()).setDomain(c.domain()).setPath(c.path()))
                        .toList());
            }
            Page page = context.newPage();
            page.setDefaultTimeout(timeoutMs);
            List<Response> responses = new ArrayList<>();
            page.onResponse(responses::add);

            // 1. The page and its own gallery.
            try {
                Response main = page.navigate(pageUrl, new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(timeoutMs));
                log.info("Browser opened {}: HTTP {}, title '{}'", pageUrl, main == null ? "?" : main.status(),
                        page.title());
                page.evaluate(SCROLL_JS);
                page.waitForTimeout(2000);
                @SuppressWarnings("unchecked")
                List<String> domImages = (List<String>) page.evaluate(DOM_IMAGES_JS);
                List<String> shown = domImages.stream()
                        .filter(u -> pageImageFilter == null || pageImageFilter.matcher(u).find())
                        .distinct().toList();
                log.info("Page shows {} images ({} match the filter), e.g. {}", domImages.size(), shown.size(),
                        shown.stream().limit(5).toList());
            } catch (PlaywrightException e) {
                log.info("Could not open {} before loading photos: {}", pageUrl, e.getMessage());
            }
            if (pageImageFilter != null) {
                pageImages.addAll(capture(List.copyOf(responses), pageImageFilter));
            }
            logAnswers("Page image answers", List.copyOf(responses), pageImageFilter);

            // 2. The requested photos, as <img> elements on the page.
            int before = responses.size();
            int rounds = candidates.stream().mapToInt(List::size).max().orElse(0);
            for (int round = 0; round < rounds; round++) {
                Map<String, Integer> wanted = new LinkedHashMap<>();
                for (int i = 0; i < candidates.size(); i++) {
                    if (!got.containsKey(i) && round < candidates.get(i).size()) {
                        wanted.put(candidates.get(i).get(round), i);
                    }
                }
                if (wanted.isEmpty()) {
                    break;
                }
                page.evaluate(ADD_IMAGES_JS, new ArrayList<>(wanted.keySet()));
                long deadline = System.currentTimeMillis() + (long) Math.min(timeoutMs, 15_000);
                while (System.currentTimeMillis() < deadline && !allAnswered(responses, wanted.keySet())) {
                    page.waitForTimeout(250);
                }
                // Snapshot: reading a body lets Playwright deliver more events into the list.
                for (Response r : List.copyOf(responses)) {
                    Integer index = wanted.get(r.url());
                    if (index == null || got.containsKey(index) || r.status() != 200) {
                        continue;
                    }
                    try {
                        byte[] body = r.body();
                        if (body != null && body.length > 0) {
                            got.put(index, body);
                        }
                    } catch (PlaywrightException e) {
                        log.debug("No body for photo {}: {}", r.url(), e.getMessage());
                    }
                }
            }
            List<Response> requestedAnswers = List.copyOf(responses).subList(before, responses.size());
            logAnswers("Requested photo answers", requestedAnswers, null);
            browser.close();
        } catch (PlaywrightException e) {
            log.warn("Browser photo download failed for {}: {}", pageUrl, e.getMessage());
        }
        log.info("Browser photos for {}: {} of {} requested, {} loaded by the page, {} ms", pageUrl, got.size(),
                candidates.size(), pageImages.size(), System.currentTimeMillis() - started);
        return new BrowserImages(got, pageImages);
    }

    /** Images the page loaded (status 200, image type) whose URL matches the filter, without duplicates. */
    private static List<CapturedImage> capture(List<Response> responses, Pattern filter) {
        List<CapturedImage> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Response r : responses) {
            String type = r.headers().getOrDefault("content-type", "");
            if (r.status() != 200 || !type.contains("image") || !filter.matcher(r.url()).find()
                    || !seen.add(r.url())) {
                continue;
            }
            try {
                byte[] body = r.body();
                if (body != null && body.length > 0) {
                    out.add(new CapturedImage(r.url(), body));
                }
            } catch (PlaywrightException e) {
                log.debug("No body for page image {}: {}", r.url(), e.getMessage());
            }
        }
        return out;
    }

    /** One line: how the server answered image requests, e.g. {200 image/jpeg=12, 403 text/html=30} + a sample. */
    private static void logAnswers(String label, List<Response> responses, Pattern filter) {
        Map<String, Integer> counts = new TreeMap<>();
        List<String> sample = new ArrayList<>();
        for (Response r : responses) {
            String type = r.headers().getOrDefault("content-type", "");
            boolean imageLike = type.contains("image") || r.request().resourceType().equals("image");
            if (!imageLike || (filter != null && !filter.matcher(r.url()).find())) {
                continue;
            }
            counts.merge(r.status() + " " + type.split(";")[0], 1, Integer::sum);
            if (sample.size() < 3) {
                sample.add(r.status() + " " + r.url());
            }
        }
        log.info("{}: {} e.g. {}", label, counts, sample);
    }

    private static boolean allAnswered(List<Response> responses, Set<String> urls) {
        Set<String> answered = new HashSet<>();
        for (Response r : List.copyOf(responses)) {
            answered.add(r.url());
        }
        return answered.containsAll(urls);
    }

    /** After this long without a page behind a bot check, its browser is closed (opened again when needed). */
    static final long CHECK_IDLE_MINUTES = 10;

    // the browser for pages behind a bot check: kept open with its cookies, like a visitor's, so the check is passed
    // once and not for every listing; used on the check-browser thread only (Playwright is not thread-safe)
    private final ScheduledExecutorService checkThread = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "check-browser");
        t.setDaemon(true);
        return t;
    });
    private Playwright checkPlaywright;
    private Browser checkBrowser;
    private BrowserContext checkContext;
    private Page checkPage;
    private long checkLastUse;
    private boolean idleCloserStarted;

    @Override
    public Optional<RenderedPage> renderWhen(String url, Pattern ready) {
        if (!enabled()) {
            return Optional.empty();
        }
        long timeoutMs = props.importer().browser().timeoutSeconds() * 1000L;
        startIdleCloser();
        Future<Optional<RenderedPage>> page = checkThread.submit(() -> renderWhenHere(url, ready, timeoutMs));
        try {
            return page.get(2 * timeoutMs + 30_000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            page.cancel(true);
            return Optional.empty();
        } catch (TimeoutException | ExecutionException e) {
            page.cancel(true);
            log.warn("Browser rendering failed for {}: {}", url, e.toString());
            return Optional.empty();
        }
    }

    private synchronized void startIdleCloser() {
        if (!idleCloserStarted) {
            idleCloserStarted = true;
            checkThread.scheduleWithFixedDelay(this::closeIdleCheckBrowser, 1, 1, TimeUnit.MINUTES);
        }
    }

    /**
     * On the check-browser thread: the kept browser's one tab goes to the listing, as a visitor clicks from page to
     * page (its cookies stay, the previous listing is the referrer; a tab per listing, opened and closed, was blocked
     * sooner); a failed check starts afresh.
     */
    private Optional<RenderedPage> renderWhenHere(String url, Pattern ready, long timeoutMs) {
        long started = System.currentTimeMillis();
        checkLastUse = started;
        try {
            Page page = checkPage(timeoutMs);
            Response main = page.navigate(url, new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(timeoutMs));
            long deadline = started + timeoutMs;
            String html = "";
            int pages = 0;
            while (System.currentTimeMillis() < deadline) {
                try {
                    html = page.content();
                    if (ready.matcher(html).find()) {
                        log.info("Rendered {} in {} ms (HTTP {}, ready after {} checks)", url,
                                System.currentTimeMillis() - started, main == null ? "?" : main.status(), pages);
                        return Optional.of(new RenderedPage(html, List.of()));
                    }
                } catch (PlaywrightException e) {
                    // the page is navigating (a check page reloading itself); look again
                }
                pages++;
                page.waitForTimeout(500);
            }
            log.warn("{} did not become ready in {} ms; last page {} characters, title '{}'", url,
                    System.currentTimeMillis() - started, html.length(), titleOf(html));
            closeCheckBrowser(); // not passed with these cookies: the next listing starts afresh
            return Optional.empty();
        } catch (PlaywrightException e) {
            log.warn("Browser rendering failed for {}: {}", url, e.getMessage());
            closeCheckBrowser();
            return Optional.empty();
        } finally {
            checkLastUse = System.currentTimeMillis();
        }
    }

    /** The kept browser's one tab, opened with the browser (and again if it was closed). */
    private Page checkPage(long timeoutMs) {
        BrowserContext context = checkContext();
        if (checkPage == null || checkPage.isClosed()) {
            checkPage = context.newPage();
            checkPage.setDefaultTimeout(timeoutMs);
        }
        return checkPage;
    }

    private BrowserContext checkContext() {
        if (checkContext != null && checkBrowser != null && checkBrowser.isConnected()) {
            return checkContext;
        }
        closeCheckBrowser();
        checkPlaywright = Playwright.create();
        checkBrowser = launchForCheck(checkPlaywright);
        checkContext = checkBrowser.newContext(new Browser.NewContextOptions()
                .setUserAgent(ownAgent(checkBrowser, checkHeadless))
                .setLocale("en-US"));
        log.info("Browser for pages behind a bot check opened: {} ({})", checkBrowser.version(),
                checkHeadless ? "headless" : "in a window");
        return checkContext;
    }

    private void closeIdleCheckBrowser() {
        if (checkBrowser != null
                && System.currentTimeMillis() - checkLastUse > TimeUnit.MINUTES.toMillis(CHECK_IDLE_MINUTES)) {
            closeCheckBrowser();
            log.info("Browser for pages behind a bot check closed after {} idle minutes", CHECK_IDLE_MINUTES);
        }
    }

    private void closeCheckBrowser() {
        try {
            if (checkPlaywright != null) {
                checkPlaywright.close(); // closes its browser and contexts too
            }
        } catch (PlaywrightException e) {
            // already gone
        } finally {
            checkPlaywright = null;
            checkBrowser = null;
            checkContext = null;
            checkPage = null;
        }
    }

    @Override
    public void destroy() {
        try {
            checkThread.submit(this::closeCheckBrowser).get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // shutting down anyway
        }
        checkThread.shutdownNow();
    }

    private static String titleOf(String html) {
        int a = html.indexOf("<title>");
        int b = a < 0 ? -1 : html.indexOf("</title>", a);
        return b < 0 ? "" : html.substring(a + 7, Math.min(b, a + 87));
    }

    @Override
    public synchronized Optional<RenderedPage> render(String url, List<Pattern> clickTexts, Pattern responseHint) {
        if (!enabled()) {
            return Optional.empty();
        }
        double timeoutMs = props.importer().browser().timeoutSeconds() * 1000.0;
        long started = System.currentTimeMillis();
        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
            BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                    .setUserAgent(props.importer().userAgent())
                    .setLocale("en-US"));
            Page page = context.newPage();
            page.setDefaultTimeout(timeoutMs);

            // Keep the responses; read their bodies after loading (not inside the event handler).
            List<Response> responses = new ArrayList<>();
            page.onResponse(responses::add);

            page.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.NETWORKIDLE).setTimeout(timeoutMs));
            page.waitForTimeout(1500);

            List<String> texts = new ArrayList<>();
            for (Pattern caption : clickTexts) {
                Locator matches = page.getByText(caption);
                int count = Math.min(matches.count(), 2);
                for (int i = 0; i < count; i++) {
                    try {
                        matches.nth(i).click(new Locator.ClickOptions().setTimeout(3000));
                        page.waitForTimeout(1000);
                        texts.add(page.innerText("body"));
                    } catch (PlaywrightException e) {
                        log.debug("Could not click '{}' on {}: {}", caption, url, e.getMessage());
                    }
                }
            }
            String html = page.content();

            if (responseHint != null) {
                for (Response r : responses) {
                    try {
                        String type = r.headers().getOrDefault("content-type", "");
                        if (r.status() == 200 && (type.contains("json") || type.contains("x-component"))) {
                            String body = r.text();
                            if (responseHint.matcher(body).find()) {
                                texts.add(body);
                            }
                        }
                    } catch (PlaywrightException e) {
                        log.debug("Skipping response body of {}: {}", r.url(), e.getMessage());
                    }
                }
            }
            browser.close();
            log.info("Rendered {} in {} ms ({} extra texts)", url, System.currentTimeMillis() - started, texts.size());
            return Optional.of(new RenderedPage(html, texts));
        } catch (PlaywrightException e) {
            log.warn("Browser rendering failed for {}: {}", url, e.getMessage());
            return Optional.empty();
        }
    }
}
