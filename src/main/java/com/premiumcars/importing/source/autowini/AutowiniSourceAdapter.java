package com.premiumcars.importing.source.autowini;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.importing.ImportedCar;
import com.premiumcars.importing.SourceAdapter;
import com.premiumcars.importing.browser.PageRenderer;
import com.premiumcars.importing.browser.PageRenderer.BrowserImages;
import com.premiumcars.importing.browser.PageRenderer.CapturedImage;
import com.premiumcars.importing.source.autowini.AutowiniPageParser.ParsedPage;
import com.premiumcars.media.ImageDownloader;
import com.premiumcars.media.ImageDownloader.DownloadedImage;

/**
 * autowini.com (South Korea). Pages and prices are read signed out, only the photos after the first 5 need a
 * member's session ({@link AutowiniClient}). The price is the one autowini shows buyers (BIS price, USD, FOB Incheon),
 * from its API or, without it, the desktop page; when there is none the admin enters it on import.
 */
@Component
@Order(20)
public class AutowiniSourceAdapter implements SourceAdapter {

    private static final Logger log = LoggerFactory.getLogger(AutowiniSourceAdapter.class);

    private final AutowiniClient client;
    private final PageRenderer renderer;

    public AutowiniSourceAdapter(AutowiniClient client, PageRenderer renderer) {
        this.client = client;
        this.renderer = renderer;
    }

    @Override
    public CarSource source() {
        return CarSource.AUTOWINI;
    }

    @Override
    public boolean supports(URI url) {
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        return host.equals("autowini.com") || host.endsWith(".autowini.com");
    }

    @Override
    public URI canonicalUrl(URI url) {
        String id = AutowiniPageParser.itemId(url.toString());
        return id == null ? url : URI.create(AutowiniPageParser.desktopUrl(id));
    }

    @Override
    public String referer(URI listingUrl) {
        return "https://www.autowini.com/";
    }

    /**
     * Without a price (neither on the page nor from autowini's API) there is nothing to sell the car for: the import
     * is refused unless the admin enters the price.
     */
    @Override
    public boolean requiresPrice() {
        return true;
    }

    @Override
    public HttpClient imageClient() {
        return client.sessionClient();
    }

    @Override
    public List<String> imageCandidates(String imageUrl) {
        return AutowiniPageParser.imageCandidates(imageUrl);
    }

    /** Photo files of a listing, wherever autowini serves them from; logos and icons are filtered out by size. */
    private static final Pattern PAGE_PHOTOS = Pattern.compile("(?i)(imagebox\\.autowini|/upload/)");
    private static final int MIN_PHOTO_BYTES = 15 * 1024;

    /**
     * imagebox.autowini.com answers 403 (an autowini error page) to plain HTTP clients, even with the session
     * cookies. So the missing photos are loaded in headless Chromium on the listing page, with the session
     * cookies: first the photos the page's own gallery loads, then the parsed URLs as {@code <img>} elements.
     */
    @Override
    public Map<Integer, DownloadedImage> imagesFromBrowser(URI listingUrl, List<String> imageUrls) {
        if (!renderer.enabled()) {
            log.warn("autowini photos need the headless browser, which is off (APP_IMPORTER_BROWSER_ENABLED=false)");
            return Map.of();
        }
        List<List<String>> candidates = imageUrls.stream().map(AutowiniPageParser::imageCandidates).toList();
        BrowserImages loaded = renderer.loadImages(listingUrl.toString(), candidates, client.browserCookies(),
                PAGE_PHOTOS);

        Map<Integer, DownloadedImage> out = new HashMap<>();
        loaded.requested().forEach((i, bytes) -> ImageDownloader.accept(bytes).ifPresent(img -> out.put(i, img)));
        if (out.size() < imageUrls.size()) {
            fillFromPage(out, imageUrls.size(), loaded.pageImages());
        }
        return out;
    }

    /** Puts the gallery photos the page loaded into the still empty slots, in page order, one per photo. */
    static void fillFromPage(Map<Integer, DownloadedImage> out, int slots, List<CapturedImage> pageImages) {
        Map<String, DownloadedImage> byPhoto = new LinkedHashMap<>();
        for (CapturedImage c : pageImages) {
            if (c.bytes().length < MIN_PHOTO_BYTES) {
                continue;
            }
            ImageDownloader.accept(c.bytes()).ifPresent(img -> byPhoto.merge(photoKey(c.url()), img,
                    (a, b) -> a.bytes().length >= b.bytes().length ? a : b)); // keep the larger size
        }
        Set<String> used = new HashSet<>();
        var photos = byPhoto.entrySet().iterator();
        for (int i = 0; i < slots && photos.hasNext(); i++) {
            if (!out.containsKey(i)) {
                var next = photos.next();
                if (used.add(next.getKey())) {
                    out.put(i, next.getValue());
                }
            }
        }
    }

    /**
     * The listing with the price buyers see: autowini's API price ({@link AutowiniClient#itemPrices}), which its
     * pages show. The mobile page has no price in its HTML at all; the desktop page's hidden field is not that price
     * any more. Without an API price the page stays as it is (the page's figure, or entered by hand).
     */
    static ParsedPage withPrice(ParsedPage page, AutowiniClient.ApiPrices prices) {
        if (prices == null) {
            return page;
        }
        var discount = prices.discountedPrice() == null ? null : prices.bisPrice().subtract(prices.discountedPrice());
        return new ParsedPage(page.itemId(), page.fields(), prices.bisPrice(), "USD", discount, page.images(),
                page.optionGroups());
    }

    /**
     * The price in euro as autowini shows it: the USD price times autowini's own rate, rounded up to whole euro as
     * its pages do (the discount too). Unchanged when the price is not in USD or there is no rate.
     */
    static ParsedPage inEuro(ParsedPage page, BigDecimal usdToEur) {
        if (page.price() == null || !"USD".equals(page.currency()) || usdToEur == null) {
            return page;
        }
        BigDecimal discount = page.discount() == null ? null : euro(page.discount(), usdToEur);
        return new ParsedPage(page.itemId(), page.fields(), euro(page.price(), usdToEur), "EUR", discount,
                page.images(), page.optionGroups());
    }

    private static BigDecimal euro(BigDecimal usd, BigDecimal rate) {
        return usd.multiply(rate).setScale(0, RoundingMode.CEILING);
    }

    /** ".../5d6db85f-..._1024.jpg" and ".../5d6db85f-..._320.jpg" are the same photo. */
    static String photoKey(String url) {
        String path = url.replaceAll("[?#].*$", "");
        String file = path.substring(path.lastIndexOf('/') + 1);
        return file.replaceAll("(?i)(_(320|640|1024|1280|org|orig))?\\.(jpe?g|png|webp|avif)$", "");
    }

    /** autowini's euro rate is asked again after this long (it answers with a TTL of an hour). */
    static final long RATE_TTL_MS = 30 * 60_000L;
    private volatile BigDecimal rate;
    private volatile long rateAt;

    @Override
    public boolean readsPriceAlone() {
        return true;
    }

    /**
     * The API price in euro as {@link #importFrom} takes it (USD x autowini's own rate, rounded up), the rate kept for
     * {@value #RATE_TTL_MS} ms; USD when the rate cannot be read; null when the API gives no price.
     */
    @Override
    public ListingPrice priceAlone(URI canonicalUrl) {
        String id = AutowiniPageParser.itemId(canonicalUrl.toString());
        if (id == null) {
            return null;
        }
        AutowiniClient.ApiPrices api = client.itemPrices(id);
        if (api == null) {
            return null;
        }
        BigDecimal r = currentRate();
        return r == null ? new ListingPrice(api.bisPrice(), "USD") : new ListingPrice(euro(api.bisPrice(), r), "EUR");
    }

    private BigDecimal currentRate() {
        BigDecimal r = rate;
        if (r == null || System.currentTimeMillis() - rateAt > RATE_TTL_MS) {
            synchronized (this) {
                if (rate == null || System.currentTimeMillis() - rateAt > RATE_TTL_MS) {
                    BigDecimal fresh = client.usdToEurRate();
                    if (fresh != null) {
                        rate = fresh;
                        rateAt = System.currentTimeMillis();
                    } else if (rate == null) {
                        return null;
                    }
                }
                r = rate;
            }
        }
        return r;
    }

    @Override
    public String listingRef(URI canonicalUrl) {
        return AutowiniPageParser.itemId(canonicalUrl.toString());
    }

    @Override
    public ImportedCar importFrom(URI url) {
        String id = AutowiniPageParser.itemId(url.toString());
        if (id == null) {
            throw new BadRequestException("Not an autowini listing link (expected .../Cars/IC1234567/...)");
        }
        String desktopUrl = AutowiniPageParser.desktopUrl(id);
        AutowiniClient.Listing listing = client.fetchListing(desktopUrl, AutowiniPageParser.mobileUrl(id));
        ParsedPage page = AutowiniPageParser.parse(listing.html(), id);
        List<String> warnings = new ArrayList<>();
        // The price buyers see is the API's (autowini's own pages and lists show it). Since Nov 2026 the desktop
        // page's hidden i_iBisPrice is lower than it (USD 300 on the listing checked), so it is only the fallback.
        BigDecimal pagePrice = page.price();
        AutowiniClient.ApiPrices api = client.itemPrices(id);
        page = withPrice(page, api);
        if (api == null && pagePrice != null) {
            warnings.add("autowini's price API gave no price: the page's own figure (" + page.currency() + " "
                    + pagePrice.toPlainString() + ") is used, which may be lower than the price autowini shows."
                    + " Check the price.");
        }
        if (page.price() != null && "USD".equals(page.currency())) {
            BigDecimal usd = page.price();
            BigDecimal rate = client.usdToEurRate();
            page = inEuro(page, rate);
            if (rate == null) {
                warnings.add("autowini's euro rate could not be read: the price stays USD " + usd.toPlainString()
                        + " and is converted at the ECB rate, which is lower than the euro price autowini shows."
                        + " Check the price.");
            } else {
                warnings.add("Price: USD " + usd.toPlainString() + " × autowini's rate " + rate.stripTrailingZeros()
                        .toPlainString() + " = EUR " + page.price().toPlainString() + ", as autowini shows it in euro.");
            }
        }
        CarSpecs specs = AutowiniPageParser.toSpecs(page);
        if (specs.make() == null) {
            // the page's layout changed again: no car named "Car" without a make goes on the site
            throw new BadRequestException("autowini's page " + desktopUrl + " shows no make: its layout may have"
                    + " changed (AutowiniPageParser). Nothing was imported.");
        }

        if (specs.fuelType() != null && specs.fuelType().hasTractionBattery()) {
            warnings.add("autowini does not list battery capacity or electric range: enter them manually.");
        }
        if (page.discount() != null) {
            warnings.add("autowini shows a discount of " + page.currency() + " " + page.discount().toPlainString()
                    + " on this car; the price above is without it.");
        }
        Photos photos = allImages(id, page.images(), AutowiniPageParser.totalImageCount(listing.html()), warnings);
        return new ImportedCar(page.itemId(), page.fields().get("location"), specs, page.price(), page.currency(),
                photos.urls(), warnings, photos.total());
    }

    /** What autowini shows visitors since Dec 2026. */
    static final int VISITOR_PHOTOS = 5;

    /** @param total how many photos autowini says the listing has; 0 = it did not say, there may be more */
    record Photos(List<String> urls, int total) {
    }

    /**
     * The listing's photos: the page's own while it shows them all; when it states more than it shows (since Dec
     * 2026 the page carries only the first 5 for everybody), all of them from autowini's API
     * ({@link AutowiniClient#itemImages}), the page's as the fallback.
     */
    Photos allImages(String listingId, List<String> pageImages, int total, List<String> warnings) {
        boolean unknown = total == 0 && pageImages.size() <= VISITOR_PHOTOS;
        if (total <= pageImages.size() && !unknown) {
            return new Photos(pageImages, pageImages.size());
        }
        AutowiniClient.ItemImages api;
        try {
            api = client.itemImages(listingId);
        } catch (RuntimeException e) {
            log.info("autowini {}: photos from the API failed: {}", listingId, e.getMessage());
            api = null;
        }
        List<String> chosen = api != null && api.urls().size() > pageImages.size() ? api.urls() : pageImages;
        int of = Math.max(total, api == null ? 0 : api.total());
        if (chosen.size() < of) {
            log.warn("autowini {}: only {} of {} photos could be read", listingId, chosen.size(), of);
            warnings.add("Only " + chosen.size() + " of the listing's " + of + " photos could be read from autowini.");
        }
        return new Photos(chosen, unknown && api == null ? 0 : of);
    }
}
