package com.premiumcars.catalog.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.premiumcars.autoimport.AutoImportInstance;
import com.premiumcars.catalog.domain.Car;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.PricingInputs;
import com.premiumcars.catalog.repo.CarRepository;
import com.premiumcars.catalog.repo.PriceRecalcRepository;
import com.premiumcars.catalog.repo.PriceRecalcRepository.Item;
import com.premiumcars.catalog.repo.PriceRecalcRepository.Run;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.common.PageResponse;
import com.premiumcars.importing.ImportService;
import com.premiumcars.importing.SourceAdapter;
import com.premiumcars.pricing.ExchangeRateProvider;
import com.premiumcars.pricing.PriceBreakdown;
import com.premiumcars.pricing.PriceProfile;
import com.premiumcars.pricing.PricingProfile;
import com.premiumcars.pricing.PricingProfileRepository;
import com.premiumcars.social.PostedChannels;

/**
 * Recalculates the price of every car (of one site or of all), only when an admin starts it (admin panel "Цени"):
 * with today's formulas and exchange rates, from the FOB price kept at the import ({@link Mode#STORED}) or from the
 * price the listing shows now ({@link Mode#SOURCE}: each listing is read again, one at a time and a second apart, so
 * thousands of cars take hours). Cars whose final price was set by hand keep it. The report lists the cars whose
 * price changed (and those whose listing could not be read), with where each one was posted, to update the posts.
 * One recalculation at a time, in the background. The cars go in the order of their ids and the run keeps how far it
 * got ({@code last_car_id}), so a run cut by a restart continues after startup where it stopped.
 */
@Service
public class PriceRecalcService {

    /**
     * false on a second server that shares this database only to run the automatic import (premium-cars-infra
     * "local-worker"): production keeps doing this job alone.
     */
    @org.springframework.beans.factory.annotation.Value("${app.background-jobs:true}")
    private boolean backgroundJobs = true;

    /**
     * How many listings a recalculation reads at once where the site gives a listing's price with one light
     * request ({@link ImportService#readsPriceAlone}: autowini's item API); the others are read one at a time.
     */
    @org.springframework.beans.factory.annotation.Value("${app.price-recalc.parallel:10}")
    private int parallel = 10;

    private static final Logger log = LoggerFactory.getLogger(PriceRecalcService.class);

    /** Where the FOB price comes from. */
    public enum Mode { STORED, SOURCE }

    /** Sites whose listings can be read again. */
    static final Set<CarSource> READABLE = EnumSet.of(CarSource.AUTOWINI, CarSource.GUAZI, CarSource.AUTOHOME,
            CarSource.AUTOTRADER_CA);
    private static final long SOURCE_PAUSE_MS = 1_000;
    private static final int PROGRESS_EVERY = 20;

    private final CarRepository cars;
    private final CarMapper mapper;
    private final PricingProfileRepository profiles;
    private final PriceRecalcRepository runs;
    private final PostedChannels posted;
    private final ImportService importService;
    private final TransactionTemplate tx;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "price-recalc");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean busy;
    private volatile boolean stopping;

    private final AutoImportInstance instance;
    private final ExchangeRateProvider rates;

    public PriceRecalcService(CarRepository cars, CarMapper mapper, PricingProfileRepository profiles,
                              PriceRecalcRepository runs, PostedChannels posted, ImportService importService,
                              PlatformTransactionManager transactions, AutoImportInstance instance,
                              ExchangeRateProvider rates) {
        this.instance = instance;
        this.rates = rates;
        this.cars = cars;
        this.mapper = mapper;
        this.profiles = profiles;
        this.runs = runs;
        this.posted = posted;
        this.importService = importService;
        this.tx = new TransactionTemplate(transactions);
    }

    /** The counters of a run so far (a new run starts from zero, a resumed one from what it had). */
    record Counters(int processed, int changed, int fixed, int failed) {

        static final Counters ZERO = new Counters(0, 0, 0, 0);
    }

    /**
     * At startup: a recalculation the restart cut (still RUNNING) continues on the background thread from the car
     * after the last one it did, with its counters and its report so far; one that cannot (started before 041,
     * or its site or mode unknown) is marked FAILED as far as it got, as are older ones (only one runs at a time).
     */
    @EventListener(ApplicationReadyEvent.class)
    public void resumeInterrupted() {
        if (backgroundJobs) {
            resumeRunning();
        }
    }

    /** The runs marked RUNNING: the newest continues when it can, the others are abandoned (tests call it). */
    public synchronized void resumeRunning() {
        if (busy) {
            return; // a run goes on here: nothing was cut
        }
        boolean resumed = false;
        for (Run r : runs.findRunning()) {
            if (importedElsewhere(r)) {
                continue; // the nightly import's recalculation of a site another server imports: its run, not ours
            }
            if (resumed || !resume(r)) {
                runs.abandon(r.id());
                log.info("Price recalculation {} abandoned after the restart: {} of {} cars done", r.id(),
                        r.processed(), r.total());
            } else {
                resumed = true;
            }
        }
    }

    /** A {@value #CHANGED_MODE} run of a site this server does not import (app.auto-import.sources). */
    private boolean importedElsewhere(Run r) {
        if (!CHANGED_MODE.equals(r.mode())) {
            return false;
        }
        try {
            return !instance.runsHere(CarSource.valueOf(r.scope()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Continues a cut run in the background; false when it cannot continue. */
    private boolean resume(Run r) {
        CarSource source;
        Mode mode;
        try {
            source = "ALL".equals(r.scope()) ? null : CarSource.valueOf(r.scope());
            mode = Mode.valueOf(r.mode());
        } catch (IllegalArgumentException e) {
            return false;
        }
        // the run's cars are those that existed when it started: cars imported since then were priced at the import
        long startEnd = cars.maxIdCreatedBy(source, r.startedAt());
        PriceRecalcRepository.Position pos = runs.position(r.id()).orElse(null);
        if (pos != null && !pos.resumable()) {
            // a run from before 041: it continues after the last car it noted (some cars are done twice, none skipped)
            pos = runs.adoptPosition(r.id(), startEnd).orElse(null);
        }
        if (pos == null || !pos.resumable()) {
            return false;
        }
        if (pos.endCarId() > startEnd) {
            // a run adopted before this cap went up to the newest car at the restart, past the cars it started with
            runs.capEnd(r.id(), startEnd);
            pos = new PriceRecalcRepository.Position(pos.lastCarId(), startEnd);
        }
        long after = pos.lastCarId() == null ? 0 : pos.lastCarId();
        List<Long> ids = cars.findIds(source, after, pos.endCarId());
        Counters so = new Counters(r.processed(), r.changed(), r.fixedPrice(), r.failed());
        log.info("price recalculation {} continues after car {}: {} of {}", r.id(), after, r.processed(), r.total());
        submit(r.id(), ids, mode, so);
        return true;
    }

    /**
     * Starts a recalculation in the background.
     *
     * @param source the cars of this site, or all cars when null
     */
    public synchronized Run start(CarSource source, Mode mode, String by) {
        if (busy || runs.running()) {
            throw new BadRequestException("A recalculation is running already; wait until it ends");
        }
        List<Long> ids = cars.findIds(source);
        long id = runs.start(source == null ? "ALL" : source.name(), mode.name(), by, ids.size(),
                ids.isEmpty() ? 0 : ids.getLast());
        submit(id, ids, mode, Counters.ZERO);
        log.info("Price recalculation {} started by {}: {} cars of {}, {}", id, by, ids.size(),
                source == null ? "all sites" : source, mode);
        return runs.find(id).orElseThrow();
    }

    /** {@code price_recalc_run.mode} of the automatic import's recalculations (never resumed after a restart). */
    public static final String CHANGED_MODE = "CHANGED";
    /** A {@value #CHANGED_MODE} recalculation stops after this many unread listings in a row. */
    static final int CHANGED_MAX_UNREAD = 20;
    /**
     * In a {@value #CHANGED_MODE} recalculation, in EUR: a listing's price replaces the kept one when it differs by
     * more than this (a price in another currency by this amount at today's rate), and the nightly rate check
     * recalculates a car whose kept price at today's rate gives a FOB more than this from its kept breakdown's.
     */
    static final BigDecimal CHANGED_MIN_DIFF = BigDecimal.TEN;

    /**
     * After an automatic import's run, once that site's new cars are imported (on its import queue's thread: one
     * stream of requests per site): the cars whose price changed in the site's search have their listing read again
     * and their price recalculated, as a {@link Mode#SOURCE} recalculation with its own report ({@value #CHANGED_MODE}).
     * Skipped (null) while an admin's recalculation runs; a run cut by a restart is abandoned, one that cannot read
     * {@value #CHANGED_MAX_UNREAD} listings in a row stops, one stops when {@code goOn} says no (the site's next run
     * starts), and the cars it did not do (or could not read) wait for the next run ({@code done} hears of each car
     * done).
     */
    public Run recalculateChanged(CarSource source, List<Long> ids, String by, java.util.function.LongConsumer done,
                                  java.util.function.BooleanSupplier goOn) {
        if (busy || ids.isEmpty()) {
            return null;
        }
        long id = runs.start(source.name(), CHANGED_MODE, by, ids.size(), ids.getLast());
        log.info("Price recalculation {} for the {} cars of {} whose price changed in the search", id, ids.size(),
                source);
        run(id, ids, Mode.SOURCE, Counters.ZERO, done, CHANGED_MAX_UNREAD, goOn, CHANGED_MIN_DIFF);
        return runs.find(id).orElseThrow();
    }

    /**
     * Whether the automatic import checks every linked car's price each night against the kept FOB (the site gives a
     * listing's price with one light request: autowini) rather than only the cars whose search price moved.
     */
    public boolean checksEveryCar(CarSource source) {
        return importService.readsPriceAlone(source);
    }

    /**
     * After the nightly import's recalculation of a site whose prices are kept in its own currency (guazi USD,
     * autotrader.ca CAD): the cars whose kept price at today's rate gives a FOB in euro more than
     * {@link #CHANGED_MIN_DIFF} (EUR) away from the FOB of their kept breakdown are recalculated from the kept price
     * (no listing is read), as a {@value #CHANGED_MODE} recalculation with its own report; null when none or while
     * another recalculation runs.
     */
    public Run recalculateRateDrift(CarSource source, String by, java.util.function.BooleanSupplier goOn) {
        if (busy) {
            return null;
        }
        List<Long> ids = rateDrifted(cars.keptForeignFobs(source), rates);
        if (ids.isEmpty()) {
            log.info("Price check of {}: no car's FOB moved over {} EUR with today's rates", source, CHANGED_MIN_DIFF);
            return null;
        }
        long id = runs.start(source.name(), CHANGED_MODE, by, ids.size(), ids.getLast());
        log.info("Price recalculation {} for the {} cars of {} whose FOB moved with today's rates", id, ids.size(),
                source);
        run(id, ids, Mode.STORED, Counters.ZERO, carId -> { }, 0, goOn, BigDecimal.ZERO);
        return runs.find(id).orElseThrow();
    }

    /** The cars whose kept price at today's rate is a FOB more than {@link #CHANGED_MIN_DIFF} EUR from the kept one. */
    static List<Long> rateDrifted(List<CarRepository.KeptFob> kept, ExchangeRateProvider rates) {
        Map<String, BigDecimal> today = new java.util.HashMap<>();
        List<Long> out = new ArrayList<>();
        for (CarRepository.KeptFob k : kept) {
            if (k.fobEur() == null || k.fobEur().signum() <= 0) {
                continue;
            }
            BigDecimal rate;
            try {
                rate = today.computeIfAbsent(k.sourceCurrency(), rates::eurPerUnit);
            } catch (RuntimeException e) {
                continue; // a currency without a rate: its cars stay as they are
            }
            if (rate == null || rate.signum() <= 0) {
                continue;
            }
            BigDecimal fob = k.sourcePrice().multiply(rate);
            if (fob.subtract(k.fobEur()).abs().compareTo(CHANGED_MIN_DIFF) > 0) {
                out.add(k.id());
            }
        }
        return out;
    }

    private void submit(long id, List<Long> ids, Mode mode, Counters from) {
        busy = true;
        try {
            executor.submit(() -> {
                try {
                    run(id, ids, mode, from, carId -> { }, 0, () -> true, BigDecimal.ZERO);
                } finally {
                    busy = false;
                }
            });
        } catch (RuntimeException e) {
            busy = false;
            throw e;
        }
    }

    public List<Run> recent() {
        return runs.recent(20);
    }

    public PageResponse<Item> items(long runId, String kind, boolean onlyPosted, int page, int size) {
        return items(runId, kind, onlyPosted, null, page, size);
    }

    /** A run's report, only the car {@code carId} (the site's "Обява №") when given. */
    public PageResponse<Item> items(long runId, String kind, boolean onlyPosted, Long carId, int page, int size) {
        Run run = runs.find(runId).orElseThrow(() -> new NotFoundException("No recalculation " + runId));
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 200);
        String k = kind == null || kind.isBlank() ? null : kind.trim().toUpperCase(java.util.Locale.ROOT);
        if (k != null && !k.equals("CHANGED") && !k.equals("FAILED") && !k.equals("FIXED")) {
            throw new BadRequestException("Unknown kind: " + kind);
        }
        if ("FIXED".equals(k)) {
            return fixedPriceItems(run, onlyPosted, carId, p, s);
        }
        return PageResponse.of(runs.items(runId, k, onlyPosted, carId, p, s), p, s,
                runs.countItems(runId, k, onlyPosted, carId), Function.identity());
    }

    /**
     * The report's FIXED view: the cars of the run's scope whose final price is set by hand (a recalculation keeps
     * it), as they are now, the posted ones first. {@code oldPriceEur} is what today's formula would give,
     * {@code newPriceEur} the price set by hand. There are few such cars, so they are read whole and paged here.
     */
    private PageResponse<Item> fixedPriceItems(Run run, boolean onlyPosted, Long carId, int page, int size) {
        List<Long> ids = runs.fixedPriceCarIds(run.scope());
        if (carId != null) {
            ids = ids.contains(carId) ? List.of(carId) : List.of();
        }
        Map<Long, List<PostedChannels.Post>> posts = posted.of(ids);
        Map<PriceProfile, PricingProfile> byId = profiles.findAll().stream()
                .collect(Collectors.toMap(PricingProfile::id, Function.identity()));
        List<Item> all = new ArrayList<>();
        for (Long id : ids) {
            Car c = cars.findById(id).orElse(null);
            if (c == null) {
                continue;
            }
            List<PostedChannels.Post> carPosts = posts.getOrDefault(id, List.of());
            if (onlyPosted && carPosts.isEmpty()) {
                continue;
            }
            PricingInputs p = c.pricing();
            PricingInputs formula = new PricingInputs(p.sourcePrice(), p.sourceCurrency(), p.profile(), p.profitEur(),
                    null);
            PriceBreakdown b = formula.profile() == null ? null
                    : mapper.breakdown(formula, byId.get(formula.profile()), c.specs());
            all.add(new Item(0, c.id(), "FIXED", c.specs().title(), c.slug(), c.status().name(),
                    c.source() == null ? null : c.source().name(), c.sourceUrl(), b == null ? null : b.totalEur(),
                    p.fixedTotalEur(), p.sourcePrice(), p.sourcePrice(), p.sourceCurrency(),
                    "The final price is set by hand: recalculations keep it", new ArrayList<>(carPosts)));
        }
        all.sort(java.util.Comparator.comparing((Item i) -> i.posted().isEmpty()));
        int from = Math.min(page * size, all.size());
        return PageResponse.of(all.subList(from, Math.min(from + size, all.size())), page, size, all.size(),
                Function.identity());
    }

    public void delete(long runId) {
        if (!runs.delete(runId)) {
            throw new BadRequestException("Recalculation " + runId + " is running or does not exist");
        }
    }

    /**
     * Runs synchronously (the background task; tests call it directly): the cars in the order given (by id), each
     * car's new price, its report line and, with a line, the run's counters and position saved together; the
     * counters and position also every {@value #PROGRESS_EVERY} cars. A cut run continues after the position: the
     * few cars done since it was saved have no report line, so doing them again changes nothing.
     */
    void run(long runId, List<Long> ids, Mode mode, Counters from) {
        run(runId, ids, mode, from, carId -> { }, 0, () -> true, BigDecimal.ZERO);
    }

    /** What reading a listing gave: its price, or why it could not be read; null = not read. */
    private record Read(SourceAdapter.ListingPrice price, RuntimeException error) {
    }

    /**
     * The chunk's listings read (SOURCE mode): those of sites that give a price alone at the same time, the others
     * one after another; then one pause.
     */
    private Map<Long, Read> readChunk(List<Car> chunk, Mode mode) {
        Map<Long, Read> out = new java.util.HashMap<>();
        if (mode != Mode.SOURCE) {
            return out;
        }
        List<Car> readable = chunk.stream()
                .filter(c -> c.sourceUrl() != null && READABLE.contains(c.source()))
                .toList();
        if (readable.isEmpty()) {
            return out;
        }
        List<Car> together = readable.stream().filter(c -> importService.readsPriceAlone(c.source())).toList();
        if (!together.isEmpty()) {
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                Map<Long, java.util.concurrent.Future<Read>> futures = new java.util.LinkedHashMap<>();
                for (Car c : together) {
                    futures.put(c.id(), pool.submit(() -> read(c)));
                }
                for (var e : futures.entrySet()) {
                    try {
                        out.put(e.getKey(), e.getValue().get());
                    } catch (java.util.concurrent.ExecutionException ex) {
                        out.put(e.getKey(), new Read(null, new IllegalStateException(ex.getCause())));
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Interrupted", ex);
                    }
                }
            }
        }
        for (Car c : readable) {
            if (!out.containsKey(c.id())) {
                out.put(c.id(), read(c));
            }
        }
        pause();
        return out;
    }

    private Read read(Car c) {
        try {
            return new Read(importService.readPrice(c.sourceUrl()), null);
        } catch (RuntimeException e) {
            return new Read(null, e);
        }
    }

    /** Cars read at once: {@link #parallel} where the first car's site gives a price alone, otherwise one. */
    private int chunkSize(List<Long> ids, int from, Mode mode) {
        if (mode != Mode.SOURCE || parallel <= 1) {
            return 1;
        }
        Car first = cars.findById(ids.get(from)).orElse(null);
        return first != null && first.source() != null && importService.readsPriceAlone(first.source())
                ? parallel : 1;
    }

    /**
     * As above; {@code onCar} hears of each car once its new price is saved (or it needed none), not of a car whose
     * listing could not be read; {@code maxUnreadInRow} > 0 ends the run (FAILED) after that many such cars in a row
     * (the site refuses the server: the rest wait for another run); it ends (DONE, with a note) as soon as
     * {@code goOn} says no.
     */
    void run(long runId, List<Long> ids, Mode mode, Counters from, java.util.function.LongConsumer onCar,
             int maxUnreadInRow, java.util.function.BooleanSupplier goOn, BigDecimal minDiff) {
        Map<PriceProfile, PricingProfile> byId = profiles.findAll().stream()
                .collect(Collectors.toMap(PricingProfile::id, Function.identity()));
        Counters done = from;
        Long last = null;
        int sinceProgress = 0;
        int unreadInRow = 0;
        try {
            List<Car> chunk = List.of();
            Map<Long, Read> reads = Map.of();
            int next = 0;
            for (int i = 0; i < ids.size(); i++) {
                Long carId = ids.get(i);
                if (stopping) {
                    // the server is shutting down: the run stays RUNNING and continues after the restart
                    progress(runId, done, last);
                    log.info("Price recalculation {} stops for the shutdown after car {}: {} done", runId, last,
                            done.processed());
                    return;
                }
                if (!goOn.getAsBoolean()) {
                    progress(runId, done, last);
                    runs.finish(runId, "DONE", "Stopped after " + done.processed() + " cars: the site's next import"
                            + " run started; the other cars wait for the next run");
                    log.info("Price recalculation {} stops: the site's import run started", runId);
                    return;
                }
                if (i >= next) {
                    int size = chunkSize(ids, i, mode);
                    next = Math.min(ids.size(), i + size);
                    chunk = ids.subList(i, next).stream().map(id -> cars.findById(id).orElse(null))
                            .filter(Objects::nonNull).toList();
                    reads = readChunk(chunk, mode);
                }
                Car c = chunk.stream().filter(x -> x.id() == carId).findFirst().orElse(null);
                Outcome o = c == null ? null : recalculate(c, mode, byId, reads.get(carId), minDiff);
                boolean withItem = o != null && o.item() != null;
                Counters now = new Counters(done.processed() + 1,
                        done.changed() + (withItem && !Objects.equals(scale(o.item().oldPriceEur()),
                                scale(o.item().newPriceEur())) ? 1 : 0),
                        done.fixed() + (o != null && o.fixed() ? 1 : 0),
                        done.failed() + (withItem && o.item().kind().equals("FAILED") ? 1 : 0));
                if (o != null) {
                    tx.executeWithoutResult(status -> {
                        save(c, o);
                        if (withItem) {
                            runs.addItem(runId, o.item());
                            progress(runId, now, carId);
                        }
                    });
                }
                done = now;
                last = carId;
                boolean unread = withItem && o.item().kind().equals("FAILED");
                if (!unread) {
                    onCar.accept(carId);
                }
                unreadInRow = unread ? unreadInRow + 1 : 0;
                if (maxUnreadInRow > 0 && unreadInRow >= maxUnreadInRow) {
                    progress(runId, done, last);
                    runs.finish(runId, "FAILED", unreadInRow + " listings in a row could not be read (the site"
                            + " refuses the server?): the other cars wait for the next run");
                    log.warn("Price recalculation {} stopped: {} listings in a row could not be read", runId,
                            unreadInRow);
                    return;
                }
                sinceProgress = withItem ? 0 : sinceProgress + 1;
                if (sinceProgress >= PROGRESS_EVERY) {
                    progress(runId, done, carId);
                    sinceProgress = 0;
                }
            }
            progress(runId, done, last);
            runs.finish(runId, "DONE", null);
            log.info("Price recalculation {}: {} cars, {} changed, {} with a price set by hand, {} not read", runId,
                    done.processed(), done.changed(), done.fixed(), done.failed());
        } catch (RuntimeException e) {
            if (stopping) {
                log.info("Price recalculation {} cut by the shutdown after car {}: continues after the restart",
                        runId, last);
                return;
            }
            log.warn("Price recalculation {} failed", runId, e);
            progress(runId, done, last);
            runs.finish(runId, "FAILED", e.toString());
        }
    }

    /**
     * At shutdown: the run stops after its current car with its position saved (still RUNNING), so it continues
     * after the restart; waits for that car a few seconds.
     */
    @PreDestroy
    void stop() {
        stopping = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                log.info("Price recalculation still busy at shutdown: continues from its last saved car");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void progress(long runId, Counters c, Long lastCarId) {
        runs.progress(runId, c.processed(), c.changed(), c.fixed(), c.failed(), lastCarId);
    }

    private void save(Car c, Outcome o) {
        if (o.newSourcePrice() != null) {
            cars.updateSourcePrice(c.id(), o.newSourcePrice(), o.newSourceCurrency());
        }
        cars.savePrice(c.id(), o.total(), o.breakdown());
    }

    /** What a car's recalculation gives, saved by {@link #save}; {@code newSourcePrice} null = unchanged. */
    private record Outcome(Item item, boolean fixed, BigDecimal newSourcePrice, String newSourceCurrency,
                           BigDecimal total, PriceBreakdown breakdown) {
    }

    /** The car's new price (reading its listing again in SOURCE mode, outside any transaction); saves nothing. */
    private Outcome recalculate(Car c, Mode mode, Map<PriceProfile, PricingProfile> byId, Read read,
                                BigDecimal minDiff) {
        PricingInputs p = c.pricing();
        BigDecimal oldSource = p.sourcePrice();
        BigDecimal newSource = null;
        String newCurrency = null;
        String note = null;
        boolean unread = false;
        if (read != null) {
            SourceAdapter.ListingPrice now = read.price();
            if (read.error() != null) {
                unread = true;
                note = "The listing could not be read (" + read.error().getMessage()
                        + "): recalculated from the kept FOB";
            } else if (now != null && now.price() != null && now.price().signum() > 0) {
                String currency = now.currency() == null ? "EUR" : now.currency();
                if (changed(oldSource, p.sourceCurrency(), now.price(), currency, minDiffIn(minDiff, currency, rates))) {
                    p = p.withSourcePrice(now.price(), currency);
                    newSource = now.price();
                    newCurrency = currency;
                }
            } else {
                unread = true;
                note = "The listing shows no price now (sold or an auction?): recalculated from the kept FOB";
            }
        }
        PricingProfile profile = p.profile() == null ? null : byId.get(p.profile());
        PriceBreakdown b = mapper.breakdown(p, profile, c.specs());
        BigDecimal total = b == null ? null : b.totalEur();
        boolean fixed = p.fixedTotalEur() != null;
        boolean priceChanged = !Objects.equals(scale(c.totalPriceEur()), scale(total));
        if (!priceChanged && !unread) {
            return new Outcome(null, fixed, newSource, newCurrency, total, b);
        }
        if (priceChanged && note == null && p.sourcePrice() != null && oldSource != null
                && p.sourcePrice().compareTo(oldSource) != 0) {
            note = "The source's price changed";
        }
        Item item = new Item(0, c.id(), unread ? "FAILED" : "CHANGED", c.specs().title(), c.slug(),
                c.status().name(), c.source() == null ? null : c.source().name(), c.sourceUrl(), c.totalPriceEur(),
                total, oldSource, p.sourcePrice(), p.sourceCurrency(), note, new ArrayList<>(posted.of(c.id())));
        return new Outcome(item, fixed, newSource, newCurrency, total, b);
    }

    /**
     * The minimum difference {@code minEur} (EUR) in the price's currency at today's rate; with no rate, in EUR as it
     * is.
     */
    static BigDecimal minDiffIn(BigDecimal minEur, String currency, ExchangeRateProvider rates) {
        if (minEur.signum() <= 0 || "EUR".equalsIgnoreCase(currency)) {
            return minEur;
        }
        try {
            BigDecimal rate = rates.eurPerUnit(currency);
            return rate == null || rate.signum() <= 0 ? minEur
                    : minEur.divide(rate, 2, java.math.RoundingMode.HALF_UP);
        } catch (RuntimeException e) {
            return minEur;
        }
    }

    /**
     * Whether the listing's price replaces the kept one: another currency, no kept price, or a difference over
     * {@code minDiff} in the price's currency (0 = any difference).
     */
    static boolean changed(BigDecimal kept, String keptCurrency, BigDecimal now, String currency, BigDecimal minDiff) {
        if (kept == null || kept.signum() <= 0 || !currency.equals(keptCurrency)) {
            return true;
        }
        BigDecimal diff = now.subtract(kept).abs();
        return minDiff.signum() <= 0 ? diff.signum() != 0 : diff.compareTo(minDiff) > 0;
    }

    private static BigDecimal scale(BigDecimal v) {
        return v == null ? null : v.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static void pause() {
        try {
            Thread.sleep(SOURCE_PAUSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
