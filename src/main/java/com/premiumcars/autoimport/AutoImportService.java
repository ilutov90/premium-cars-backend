package com.premiumcars.autoimport;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.premiumcars.autoimport.AutoImportDtos.BrandUpdate;
import com.premiumcars.autoimport.AutoImportDtos.BrandView;
import com.premiumcars.autoimport.AutoImportDtos.CatalogEntry;
import com.premiumcars.autoimport.AutoImportDtos.Failure;
import com.premiumcars.autoimport.AutoImportDtos.FailureDelete;
import com.premiumcars.autoimport.AutoImportDtos.Failures;
import com.premiumcars.autoimport.AutoImportDtos.Overview;
import com.premiumcars.autoimport.AutoImportDtos.Preview;
import com.premiumcars.autoimport.AutoImportDtos.SourceUpdate;
import com.premiumcars.autoimport.AutoImportDtos.SourceView;
import com.premiumcars.autoimport.AutoImportSettingsRepository.SourceSettings;
import com.premiumcars.autoimport.AutoImportTypes.Brand;
import com.premiumcars.autoimport.AutoImportTypes.BrandCount;
import com.premiumcars.autoimport.AutoImportTypes.CatalogBrand;
import com.premiumcars.autoimport.AutoImportTypes.CatalogModel;
import com.premiumcars.autoimport.AutoImportTypes.FuelOption;
import com.premiumcars.autoimport.AutoImportTypes.SourceFilters;
import com.premiumcars.autoimport.SourceSearch.SearchException;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.catalog.repo.CarPhotoGapRepository;
import com.premiumcars.common.PageResponse;
import com.premiumcars.importing.source.autowini.AutowiniClient;
import com.premiumcars.common.NotFoundException;

/** The admin panel's "Автоматичен импорт": settings, the sources' makes and models, preview, runs. */
@Service
public class AutoImportService {

    private static final Set<String> GRADES = Set.of("S", "A", "B", "C", "D");

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AutoImportService.class);

    private final AutoImportSettingsRepository settings;
    private final AutoImportListingRepository listings;
    private final AutoImportRunRepository runs;
    private final AutoImportRunner runner;
    private final AutoImportWorker worker;
    private final com.premiumcars.catalog.repo.CarRepository cars;
    private final com.premiumcars.catalog.service.CarService carService;
    private final com.premiumcars.social.PostedChannels posted;
    private final Map<CarSource, SourceSearch> searches = new EnumMap<>(CarSource.class);
    private final AutoImportInstance instance;
    private final CarPhotoGapRepository photoGaps;
    private final AutowiniClient autowini;

    public AutoImportService(AutoImportSettingsRepository settings, AutoImportListingRepository listings,
                             AutoImportRunRepository runs, AutoImportRunner runner, AutoImportWorker worker,
                             List<SourceSearch> searches, com.premiumcars.catalog.repo.CarRepository cars,
                             com.premiumcars.catalog.service.CarService carService,
                             com.premiumcars.social.PostedChannels posted, AutoImportInstance instance,
                             CarPhotoGapRepository photoGaps, AutowiniClient autowini) {
        this.photoGaps = photoGaps;
        this.autowini = autowini;
        this.instance = instance;
        this.settings = settings;
        this.listings = listings;
        this.runs = runs;
        this.runner = runner;
        this.worker = worker;
        this.cars = cars;
        this.carService = carService;
        this.posted = posted;
        searches.forEach(s -> this.searches.put(s.source(), s));
    }

    public Overview overview() {
        Map<String, Map<String, Integer>> queues = listings.stateCounts();
        List<SourceView> sources = new ArrayList<>();
        for (SourceSettings s : settings.sources()) {
            List<BrandView> brands = settings.brands(s.source()).stream()
                    .map(b -> new BrandView(b.code(), b.name(), b.enabled(), b.yearFrom(), b.models(),
                            b.excludedFuels())).toList();
            sources.add(new SourceView(s.source(), s.enabled(), s.filters(), brands,
                    queues.getOrDefault(s.source().name(), Map.of()), worker.pausedUntil(s.source()),
                    instance.runsHere(s.source()), photos(s.source())));
        }
        return new Overview(settings.enabled(), runner.running(), settings.maxMileageKm(), settings.maxPriceEur(),
                sources,
                runs.recent(30), instance.enabled());
    }

    private AutoImportDtos.PhotoGaps photos(CarSource source) {
        if (source != CarSource.AUTOWINI) {
            return null;
        }
        var c = photoGaps.counts(source);
        return new AutoImportDtos.PhotoGaps(c.waiting(), c.stuck(), c.completed(), autowini.lastSignIn());
    }

    /** The source's cars that still lack photos of their listing, a page at a time, the newest first. */
    public PageResponse<CarPhotoGapRepository.Gap> missingPhotos(CarSource source, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        return PageResponse.of(photoGaps.page(source, (long) p * s, s), p, s, photoGaps.counts(source).waiting(),
                g -> g);
    }

    public AutowiniClient.PriceCheck priceCheck(String listingId) {
        if (!listingId.matches("IC\\d{1,12}")) {
            throw new BadRequestException("Not an autowini listing id (expected IC1234567)");
        }
        return autowini.priceCheck(listingId);
    }

    /** The failures tab: a page of failed listings (filtered) and the reasons of all of them. */
    public Failures failures(CarSource source, String text, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 200);
        var rows = listings.failures(source, text, p, s);
        return new Failures(PageResponse.of(rows, p, s, listings.countFailures(source, text),
                l -> new Failure(l.source(), l.listingId(), l.url(), l.title(), l.price(), l.state(), l.attempts(),
                        l.lastError(), l.updatedAt())),
                listings.failureReasons(source));
    }

    public List<AutoImportRunRepository.Removed> removed(long runId) {
        return runs.removed(runId);
    }

    /** The runs' report, newest first, a page at a time. */
    public PageResponse<AutoImportRunRepository.Run> runs(int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        return PageResponse.of(runs.page((long) p * s, s), p, s, runs.count(), r -> r);
    }

    /** @return how many were deleted */
    public int deleteFailures(FailureDelete d) {
        if (d.all()) {
            return listings.deleteFailures(d.source(), d.text());
        }
        if (d.items() == null || d.items().isEmpty()) {
            return 0;
        }
        return listings.deleteFailures(d.items().stream()
                .map(i -> new AutoImportListingRepository.FailureKey(i.source(), i.listingId())).toList());
    }

    /** Applies to the queue at once (the worker checks it) and to the next run's new listings. */
    public Overview setMaxMileage(Integer km) {
        settings.setMaxMileageKm(km);
        return overview();
    }

    /**
     * One listing imported as several cars (the same listing id in {@code car.source_ref}: guazi's link changes with
     * the km, so a changed link was taken for a new listing before): which car stays and which go.
     *
     * @param keep   the car that stays: one with a customer order, else the one the automatic import follows, else one
     *               already posted, else the newest
     * @param delete the others, never a car with a customer order
     */
    /** @param cars the group's cars (all of them, the kept one too), to open them on the site */
    public record DuplicateGroup(String title, long keep, List<Long> delete, List<Long> posted,
                                 List<DuplicateCar> cars) {
    }

    /** @param slug the car page's address on our site; status: only PUBLISHED and RESERVED cars are shown there */
    public record DuplicateCar(long id, String slug, com.premiumcars.catalog.domain.CarStatus status) {
    }

    public record Duplicates(int groups, int cars, List<DuplicateGroup> sample) {
    }

    public Duplicates duplicates(CarSource source) {
        settingsOf(source);
        List<DuplicateGroup> groups = duplicateGroups(source);
        return new Duplicates(groups.size(), groups.stream().mapToInt(g -> g.delete().size()).sum(),
                groups.size() > 100 ? groups.subList(0, 100) : groups);
    }

    /** Deletes every duplicate car (keeping one per listing); its listing row follows the kept car. */
    public Duplicates deleteDuplicates(CarSource source) {
        settingsOf(source);
        List<DuplicateGroup> groups = duplicateGroups(source);
        int deleted = 0;
        for (DuplicateGroup g : groups) {
            listings.relinkCars(g.delete(), g.keep());
            for (Long id : g.delete()) {
                try {
                    if (carService.deleteUnlessOrdered(id)) {
                        deleted++;
                    }
                } catch (RuntimeException e) {
                    org.slf4j.LoggerFactory.getLogger(AutoImportService.class)
                            .warn("Could not delete duplicate car {}: {}", id, e.toString());
                }
            }
        }
        org.slf4j.LoggerFactory.getLogger(AutoImportService.class)
                .info("{}: {} duplicate cars deleted ({} listings)", source, deleted, groups.size());
        return new Duplicates(groups.size(), deleted, groups.size() > 100 ? groups.subList(0, 100) : groups);
    }

    private List<DuplicateGroup> duplicateGroups(CarSource source) {
        List<List<Long>> same = cars.findSameListing(source);
        Set<Long> followed = listings.carIds(source);
        Set<Long> all = new HashSet<>();
        same.forEach(all::addAll);
        Map<Long, List<com.premiumcars.social.PostedChannels.Post>> posts = posted.of(all);
        Set<Long> ordered = carService.orderedCarIds();
        List<DuplicateGroup> out = new ArrayList<>();
        for (List<Long> ids : same) {
            // a car with a customer order is kept, and never deleted as a duplicate
            long keep = ids.stream().filter(ordered::contains).reduce((a, b) -> b)
                    .or(() -> ids.stream().filter(followed::contains).reduce((a, b) -> b))
                    .or(() -> ids.stream().filter(posts::containsKey).reduce((a, b) -> b))
                    .orElse(ids.getLast());
            List<Long> delete = ids.stream().filter(id -> id != keep && !ordered.contains(id)).toList();
            if (delete.isEmpty()) {
                continue;
            }
            String title = cars.findById(keep).map(c -> c.specs().title()).orElse(null);
            List<DuplicateCar> groupCars = ids.stream().map(cars::findById).flatMap(java.util.Optional::stream)
                    .map(c -> new DuplicateCar(c.id(), c.slug(), c.status())).toList();
            out.add(new DuplicateGroup(title, keep, delete, ids.stream().filter(posts::containsKey).toList(),
                    groupCars));
        }
        return out;
    }

    /** How many cars of the source are on the site or drafts. */
    /** How many of the source's drafts {@link #publishDrafts} would put on the site. */
    public Drafts drafts(CarSource source) {
        return new Drafts(cars.findPublishableDraftIds(source).size());
    }

    /** Puts the source's drafts with a final price and photos on the site (the others stay drafts). */
    public Drafts publishDrafts(CarSource source) {
        List<Long> ids = cars.findPublishableDraftIds(source);
        for (Long id : ids) {
            carService.changeStatus(id, com.premiumcars.catalog.domain.CarStatus.PUBLISHED);
        }
        log.info("Auto-import {}: {} drafts published by an admin", source, ids.size());
        return new Drafts(ids.size());
    }

    /** @param count the drafts with a final price and photos (to publish, or just published) */
    public record Drafts(int count) {
    }

    public AutoImportListingRepository.CatalogCheck check(CarSource source) {
        settingsOf(source);
        return listings.check(source);
    }

    /**
     * Empties the source's import queue: the import stops after the listing it is on; the next run reads the site and
     * queues again what is still there and not imported.
     */
    public Overview clearQueue(CarSource source) {
        settingsOf(source);
        int n = listings.clearQueue(source);
        org.slf4j.LoggerFactory.getLogger(AutoImportService.class).info("{}: queue cleared ({} listings)", source, n);
        return overview();
    }

    /** Applies to the queue at once (the worker checks it) and to the next run (both ways). */
    public Overview setMaxPrice(Integer eur) {
        settings.setMaxPriceEur(eur);
        return overview();
    }

    public Overview setEnabled(boolean enabled) {
        settings.setEnabled(enabled);
        return overview();
    }

    @Transactional
    public Overview save(CarSource source, SourceUpdate u) {
        settingsOf(source);
        SourceFilters filters = check(source, u.filters());
        settings.updateSource(source, u.enabled(), filters);
        settings.replaceBrands(source, brands(u));
        return overview();
    }

    /** The source's makes; loaded from the site the first time. */
    public List<CatalogEntry> catalog(CarSource source) {
        settingsOf(source);
        List<CatalogBrand> brands = settings.catalog(source);
        if (brands.isEmpty()) {
            brands = refreshCatalog(source);
        }
        return brands.stream().map(b -> new CatalogEntry(b.code(), b.name())).toList();
    }

    public List<CatalogBrand> refreshCatalog(CarSource source) {
        try {
            settings.saveCatalog(source, search(source).brands());
        } catch (SearchException e) {
            throw new BadRequestException("Could not read the makes from " + source + ": " + e.getMessage(), e);
        }
        return settings.catalog(source);
    }

    /** A make's models; loaded from the site when not known yet (or when asked to). */
    public List<CatalogModel> models(CarSource source, String brandCode, boolean refresh) {
        settingsOf(source);
        CatalogBrand known = settings.catalog(source).stream().filter(b -> b.code().equals(brandCode)).findFirst()
                .orElse(null);
        if (known != null && known.models() != null && !refresh) {
            return known.models();
        }
        try {
            List<CatalogModel> models = search(source).models(brandCode);
            settings.saveModels(source, brandCode, known == null ? brandCode : known.name(), models);
            return models;
        } catch (SearchException e) {
            throw new BadRequestException("Could not read the models from " + source + ": " + e.getMessage(), e);
        }
    }

    /** How many listings the (unsaved) settings match now, per enabled make. Asks the site: takes a few seconds. */
    public Preview preview(CarSource source, SourceUpdate u) {
        settingsOf(source);
        SourceSearch search = search(source);
        SourceFilters filters = check(source, u.filters());
        List<BrandCount> counts = new ArrayList<>();
        Map<String, Integer> leftOut = listings.leftOutByBrand(source);
        int total = 0;
        int out = 0;
        String error = null;
        for (Brand b : brands(u)) {
            if (!b.enabled()) {
                continue;
            }
            try {
                int n = search.count(b, filters);
                int left = Math.min(n, leftOut.getOrDefault(b.code(), 0));
                counts.add(new BrandCount(b.code(), b.name(), n, left, null));
                total += n;
                out += left;
            } catch (SearchException e) {
                counts.add(new BrandCount(b.code(), b.name(), null, null, e.getMessage()));
                error = e.getMessage();
            }
        }
        return new Preview(source, counts, total, out, error);
    }

    /** A run now: a dry run any time, a real one only while the main switch and the source are on. */
    public Overview run(CarSource source, boolean dryRun) {
        SourceSettings s = settingsOf(source);
        requireHere(source);
        if (!dryRun && (!settings.enabled() || !s.enabled())) {
            throw new BadRequestException("Turn on the automatic import and " + source + " first");
        }
        if (!runner.submit(source, dryRun)) {
            throw new BadRequestException("A run of " + source + " is going on already: wait until it ends");
        }
        return overview();
    }

    private SourceSettings settingsOf(CarSource source) {
        return settings.source(source).orElseThrow(() -> new NotFoundException("No automatic import for " + source));
    }

    /**
     * Anything that reads a site (a run, the preview, the sites' lists) happens only on the server that runs the
     * automatic import: the other one's address may be the one the sites block.
     */
    private void requireHere(CarSource source) {
        if (!instance.runsHere(source)) {
            throw new BadRequestException("The automatic import of " + source + " runs on another server"
                    + " (app.auto-import.enabled / app.auto-import.sources here): use that server's admin panel");
        }
    }

    private SourceSearch search(CarSource source) {
        requireHere(source);
        SourceSearch s = searches.get(source);
        if (s == null) {
            throw new NotFoundException("No automatic import for " + source);
        }
        return s;
    }

    private static List<String> fuels(List<String> names) {
        return names == null ? List.of() : names.stream().map(String::trim).filter(n -> !n.isEmpty()).distinct()
                .toList();
    }

    /**
     * The fuel types of a make, or of one of its models, with their numbers of listings under the source's saved
     * filters: what the "Двигател" column offers to leave out. Asks the site.
     */
    public List<FuelOption> fuels(CarSource source, String brandCode, String modelCode, int yearFrom) {
        SourceSettings s = settingsOf(source);
        try {
            return search(source).fuels(brandCode, modelCode, yearFrom, s.filters());
        } catch (SearchException e) {
            throw new BadRequestException("Could not read the fuel types from " + source + ": " + e.getMessage(), e);
        }
    }

    /** Canada's postal code format (letters D, F, I, O, Q, U never used; W, Z never first). */
    private static final java.util.regex.Pattern POSTAL_CODE =
            java.util.regex.Pattern.compile("[ABCEGHJ-NPRSTVXY]\\d[ABCEGHJ-NPRSTV-Z]\\d[ABCEGHJ-NPRSTV-Z]\\d");

    /**
     * The source's filters checked; autotrader.ca's with their defaults where not given, the other sources without
     * autotrader.ca's.
     */
    static SourceFilters check(CarSource source, SourceFilters f) {
        for (String g : f.grades()) {
            if (!GRADES.contains(g)) {
                throw new BadRequestException("Unknown grade: " + g);
            }
        }
        if (source != CarSource.AUTOTRADER_CA) {
            return f.withAutotrader(null);
        }
        AutoImportTypes.AutotraderFilters a = f.autotraderOrDefaults();
        if (!POSTAL_CODE.matcher(a.postalCode()).matches()) {
            throw new BadRequestException("Not a Canadian postal code: " + a.postalCode());
        }
        if (a.radiusKm() < 10 || a.radiusKm() > 400) {
            throw new BadRequestException("The radius must be 10 to 400 km");
        }
        if ((a.latitude() == null) != (a.longitude() == null)) {
            throw new BadRequestException("Give both latitude and longitude, or neither");
        }
        if (a.latitude() != null && (a.latitude() < 41 || a.latitude() > 84 || a.longitude() < -142
                || a.longitude() > -52)) {
            throw new BadRequestException("The latitude and longitude are not in Canada");
        }
        return f.withAutotrader(a);
    }

    private static List<Brand> brands(SourceUpdate u) {
        List<Brand> out = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (BrandUpdate b : u.brands()) {
            if (!codes.add(b.code())) {
                throw new BadRequestException("Make " + b.name() + " is listed twice");
            }
            List<CatalogModel> models = b.models() == null ? List.of()
                    : b.models().stream().map(m -> new CatalogModel(m.code(), m.name(), fuels(m.excludedFuels())))
                            .toList();
            // the make's own exclusions count only while no model is chosen
            out.add(new Brand(b.code(), b.name().trim(), b.enabled(), b.yearFrom(), models,
                    models.isEmpty() ? fuels(b.excludedFuels()) : List.of()));
        }
        return out;
    }
}
