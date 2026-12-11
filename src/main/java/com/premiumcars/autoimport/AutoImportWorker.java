package com.premiumcars.autoimport;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.premiumcars.autoimport.AutoImportListingRepository.Listing;
import com.premiumcars.autoimport.AutoImportSettingsRepository.SourceSettings;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarStatus;
import com.premiumcars.catalog.service.CarService;
import com.premiumcars.catalog.web.dto.CarDtos.AdminCar;
import com.premiumcars.catalog.web.dto.CarDtos.ImportResult;
import com.premiumcars.importing.ImportService;
import com.premiumcars.importing.MileageOverLimitException;
import com.premiumcars.importing.NoPriceException;
import com.premiumcars.importing.SourceBlockedException;

/**
 * Imports the queued listings, each source's queue on its own thread (one listing at a time per source; autowini in
 * {@code app.auto-import.autowini-parallel} lanes at once, each with a listing of its own), with the
 * same code as an import by hand but {@value #MAX_PHOTOS} photos, and publishes each car. A car without photos stays a
 * draft; a listing without a FOB price is not saved and never read again (NO_PRICE); one over the mileage limit or
 * the highest price
 * is not saved at all (SKIPPED, PRICE_SKIPPED). Works while the main switch and the listing's source are on; another
 * failure is retried up to 3 times, then again after the next run.
 */
@Component
public class AutoImportWorker {

    private static final Logger log = LoggerFactory.getLogger(AutoImportWorker.class);

    public static final int MAX_PHOTOS = 20;
    private static final Duration MAX_REFUSAL_PAUSE = Duration.ofHours(4);
    /** A listing taking longer than this is reported in the log with where its thread is (the queue once hung). */
    static final Duration STUCK_AFTER = Duration.ofMinutes(10);

    private final AutoImportSettingsRepository settings;
    private final AutoImportListingRepository listings;
    private final ImportService importService;
    private final CarService carService;
    /**
     * Each source's queue is imported on a thread of its own, side by side (one listing at a time per source, so a
     * listing is never imported twice), and never on the scheduler's threads: a long queue (days) must not hold the
     * nightly run, the scheduled posts or the exchange rates.
     */
    private final Map<CarSource, ExecutorService> executors = new ConcurrentHashMap<>();
    private final Set<CarSource> busy = ConcurrentHashMap.newKeySet();
    /** A source that refused us (HTTP 403/429): its queue waits until then. */
    private final Map<CarSource, Instant> pausedUntil = new ConcurrentHashMap<>();
    /** The listings each source's queue is importing now (one per lane), for the stuck-listing report. */
    private final Map<CarSource, Map<Integer, Current>> current = new ConcurrentHashMap<>();
    /** The listings being imported now, so two lanes of a source never take the same one. */
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    /**
     * Listings of autowini imported at the same time (its lanes); the other sites one at a time (guazi's browser has
     * one tab, autotrader.ca is small).
     */
    @org.springframework.beans.factory.annotation.Value("${app.auto-import.autowini-parallel:3}")
    private int autowiniParallel = 3;
    /** Why each source's queue was last left alone, logged when it changes (so a silent queue says why). */
    private final Map<CarSource, String> idleReason = new ConcurrentHashMap<>();

    private record Current(String listingId, Instant since, Thread thread, boolean[] reported) {
    }
    private final Map<CarSource, Integer> refusals = new ConcurrentHashMap<>();
    private final PriceLimit priceLimit;
    private final AutoImportRunner runner;
    private final AutoImportInstance instance;

    public AutoImportWorker(AutoImportSettingsRepository settings, AutoImportListingRepository listings,
                            ImportService importService, CarService carService, PriceLimit priceLimit,
                            AutoImportRunner runner, AutoImportInstance instance) {
        this.instance = instance;
        this.settings = settings;
        this.listings = listings;
        this.importService = importService;
        this.carService = carService;
        this.priceLimit = priceLimit;
        this.runner = runner;
    }

    @Scheduled(fixedDelayString = "${app.auto-import.worker-delay:PT30S}",
            initialDelayString = "${app.auto-import.worker-initial-delay:PT1M}")
    public void work() {
        if (!instance.enabled() || !settings.enabled()) { // another server runs the import, or it is off
            return;
        }
        for (SourceSettings s : settings.sources()) {
            CarSource source = s.source();
            String reason = !s.enabled() ? "switched off"
                    : !instance.runsHere(source) ? "imported by another server (app.auto-import.sources)"
                    : paused(source) ? "paused until " + pausedUntil(source) + " (the site refused us)"
                    : runner.running(source) ? "waiting while its run reads the site"
                    : null;
            if (reason != null) { // off, refused us lately, or its run is reading the site
                noteIdle(source, reason);
                continue;
            }
            if (!busy.add(source)) { // still importing
                reportIfStuck(source);
                continue;
            }
            noteIdle(source, null);
            try {
                executors.computeIfAbsent(source, x -> Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "auto-import-worker-" + x.name().toLowerCase(java.util.Locale.ROOT));
                    t.setDaemon(true);
                    return t;
                })).submit(() -> drainLanes(source));
            } catch (RuntimeException e) {
                busy.remove(source);
                throw e;
            }
        }
    }

    /** Lanes importing the source's queue at the same time: {@link #autowiniParallel} for autowini, else one. */
    int lanes(CarSource source) {
        return source == CarSource.AUTOWINI ? Math.max(1, autowiniParallel) : 1;
    }

    /**
     * Imports the source's queue in {@link #lanes} lanes, each one listing at a time, until it is empty or the source
     * is turned off; then, once the queue is empty, the prices of the run's changed cars.
     */
    void drainLanes(CarSource source) {
        try {
            int n = lanes(source);
            boolean emptied;
            if (n == 1) {
                emptied = drain(source, 0);
            } else {
                List<java.util.concurrent.Future<Boolean>> lanes = new java.util.ArrayList<>();
                ExecutorService pool = Executors.newFixedThreadPool(n, r -> {
                    Thread t = new Thread(r, "auto-import-worker-" + source.name().toLowerCase(java.util.Locale.ROOT)
                            + "-lane");
                    t.setDaemon(true);
                    return t;
                });
                try {
                    for (int i = 0; i < n; i++) {
                        int lane = i;
                        lanes.add(pool.submit(() -> drain(source, lane)));
                        if (i < n - 1) {
                            Thread.sleep(instance.queuePause().toMillis()); // the lanes start apart
                        }
                    }
                    emptied = false;
                    for (var f : lanes) {
                        emptied |= f.get();
                    }
                } catch (java.util.concurrent.ExecutionException e) {
                    log.warn("Auto-import {} queue lane stopped: {}", source, e.getCause().toString());
                    emptied = false;
                } finally {
                    pool.shutdownNow();
                }
            }
            if (emptied && listings.nextQueued(List.of(source)).isEmpty()) {
                // the new cars are in: now the prices that changed in the run's search (once per run)
                runner.recalculateChangedAfterQueue(source);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Auto-import {} queue stopped (tried again in a moment): {}", source, e.toString());
        } finally {
            busy.remove(source);
        }
    }

    /** One lane: the next listing no other lane imports, one at a time; true when it found the queue empty. */
    boolean drain(CarSource source, int lane) throws InterruptedException {
        // one thing at a time per site: while the source's run reads its search, its queue waits
        while (settings.enabled() && settings.source(source).map(SourceSettings::enabled).orElse(false)
                && !paused(source) && !runner.running(source)) {
            Listing next = claim(source);
            if (next == null) {
                return true;
            }
            current.computeIfAbsent(source, x -> new ConcurrentHashMap<>()).put(lane,
                    new Current(next.listingId(), Instant.now(), Thread.currentThread(), new boolean[1]));
            try {
                importOne(next);
            } finally {
                current.getOrDefault(source, Map.of()).remove(lane);
                inFlight.remove(key(next.source(), next.listingId()));
            }
            Thread.sleep(instance.queuePause().toMillis()); // between two listings of a lane
        }
        return false;
    }

    /** The next queued listing of the source that no lane imports now (marked as taken); null when none. */
    private synchronized Listing claim(CarSource source) {
        Set<String> taken = new java.util.HashSet<>();
        for (String k : inFlight) {
            if (k.startsWith(source.name() + "|")) {
                taken.add(k.substring(source.name().length() + 1));
            }
        }
        Optional<Listing> next = listings.nextQueued(source, taken);
        next.ifPresent(l -> inFlight.add(key(source, l.listingId())));
        return next.orElse(null);
    }

    private static String key(CarSource source, String listingId) {
        return source.name() + "|" + listingId;
    }

    private void noteIdle(CarSource source, String reason) {
        String before = reason == null ? idleReason.remove(source) : idleReason.put(source, reason);
        if (reason != null && !reason.equals(before)) {
            log.info("Auto-import {} queue waits: {}", source, reason);
        } else if (reason == null && before != null) {
            log.info("Auto-import {} queue goes on", source);
        }
    }

    /** Logs once per listing, with its thread's stack, a listing imported for longer than {@link #STUCK_AFTER}. */
    void reportIfStuck(CarSource source) {
        for (Current c : current.getOrDefault(source, Map.of()).values()) {
            reportIfStuck(source, c);
        }
    }

    private void reportIfStuck(CarSource source, Current c) {
        if (c.reported()[0] || Duration.between(c.since(), Instant.now()).compareTo(STUCK_AFTER) < 0) {
            return;
        }
        c.reported()[0] = true;
        StringBuilder where = new StringBuilder();
        for (StackTraceElement e : c.thread().getStackTrace()) {
            where.append("\n    at ").append(e);
        }
        log.warn("Auto-import {} {}: still importing after {} min, the queue waits for it; its thread:{}", source,
                c.listingId(), Duration.between(c.since(), Instant.now()).toMinutes(), where);
    }

    /** When the source's queue goes on again after the site refused us; null when it is not paused. */
    public Instant pausedUntil(CarSource source) {
        Instant until = pausedUntil.get(source);
        return until != null && until.isAfter(Instant.now()) ? until : null;
    }

    private boolean paused(CarSource source) {
        return pausedUntil(source) != null;
    }

    /** The site refused us: 15 minutes, then twice as long each time in a row, at most 4 hours. */
    void refused(CarSource source, SourceBlockedException e) {
        int n = refusals.merge(source, 1, Integer::sum);
        Duration wait = Duration.ofMinutes(15).multipliedBy(1L << Math.min(n - 1, 4));
        if (wait.compareTo(MAX_REFUSAL_PAUSE) > 0) {
            wait = MAX_REFUSAL_PAUSE;
        }
        pausedUntil.put(source, Instant.now().plus(wait));
        log.warn("Auto-import {}: the site refused us ({}), queue paused for {} min", source, e.getMessage(),
                wait.toMinutes());
    }

    void importOne(Listing l) {
        Integer maxKm = settings.maxMileageKm();
        if (maxKm != null && l.mileageKm() != null && l.mileageKm() > maxKm) {
            listings.skipped(l.source(), l.listingId(), l.mileageKm(), "Over " + maxKm + " km: skipped");
            return;
        }
        Integer maxEur = priceLimit.maxEur();
        if (priceLimit.over(l.price(), PriceLimit.currency(l.source()), maxEur)) {
            listings.priceSkipped(l.source(), l.listingId(), "Over " + maxEur + " EUR FOB: skipped");
            return;
        }
        try {
            ImportResult r = importService.importAutomatically(l.url(), MAX_PHOTOS, maxKm, l.model());
            AdminCar car = r.car();
            if (car.price() == null && !r.alreadyImported()) {
                // no FOB price on the listing page: skipped, not put on the site with a wrong or missing price
                carService.deleteUnlessOrdered(car.id());
                listings.noPrice(l.source(), l.listingId(), "No FOB price on the listing: skipped");
                log.info("Auto-import {} {}: no FOB price, skipped", l.source(), l.listingId());
                return;
            }
            String note = null;
            if (car.status() == CarStatus.DRAFT) {
                if (car.images().isEmpty()) {
                    note = "No photos: left as a draft";
                } else if (settings.source(l.source()).map(s -> Boolean.TRUE.equals(s.filters().hideNew()))
                        .orElse(false)) {
                    note = "New cars hidden for this site: left as a draft";
                } else {
                    carService.changeStatus(car.id(), CarStatus.PUBLISHED);
                }
            }
            listings.imported(l.source(), l.listingId(), car.id(), note);
            refusals.remove(l.source());
            log.info("Auto-import {} {}: car {}{}", l.source(), l.listingId(), car.id(),
                    note == null ? " published" : " — " + note);
        } catch (SourceBlockedException e) {
            // not the listing's fault: it stays queued, the source's queue waits
            listings.retryLater(l.source(), l.listingId(), e.getMessage());
            refused(l.source(), e);
            return;
        } catch (NoPriceException e) {
            listings.noPrice(l.source(), l.listingId(), e.getMessage());
            log.info("Auto-import {} {}: no FOB price", l.source(), l.listingId());
        } catch (MileageOverLimitException e) {
            listings.skipped(l.source(), l.listingId(), e.mileageKm(), e.getMessage());
            log.info("Auto-import {} {}: {}", l.source(), l.listingId(), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Auto-import {} {} failed: {}", l.source(), l.listingId(), e.getMessage());
            listings.failed(l.source(), l.listingId(), e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }
}
