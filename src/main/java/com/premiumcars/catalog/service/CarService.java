package com.premiumcars.catalog.service;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.premiumcars.catalog.domain.Car;
import com.premiumcars.catalog.domain.CarImage;
import com.premiumcars.catalog.domain.CarSort;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.CarStatus;
import com.premiumcars.catalog.domain.PostedFilter;
import com.premiumcars.catalog.domain.MakeNames;
import com.premiumcars.catalog.domain.FuelType;
import com.premiumcars.catalog.domain.NewCarImage;
import com.premiumcars.catalog.domain.Origin;
import com.premiumcars.catalog.domain.PricingInputs;
import com.premiumcars.catalog.domain.Transmission;
import com.premiumcars.catalog.repo.CarImageRepository;
import com.premiumcars.catalog.repo.CarRepository;
import com.premiumcars.catalog.repo.CarRepository.CarPage;
import com.premiumcars.catalog.web.dto.CarDtos.AdminCar;
import com.premiumcars.catalog.web.dto.CarDtos.AdminCarCounts;
import com.premiumcars.catalog.web.dto.CarDtos.AdminCarSummary;
import com.premiumcars.catalog.web.dto.CarDtos.CarDetail;
import com.premiumcars.catalog.web.dto.CarDtos.CarSummary;
import com.premiumcars.catalog.web.dto.CarDtos.CarUpdateRequest;
import com.premiumcars.catalog.web.dto.CarDtos.FilterOptions;
import com.premiumcars.catalog.web.dto.CarFilter;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.common.PageResponse;
import com.premiumcars.importing.ImportedCar;
import com.premiumcars.media.ImageStorage;
import com.premiumcars.order.OrderRepository;
import com.premiumcars.pricing.PriceBreakdown;
import com.premiumcars.pricing.PriceProfile;
import com.premiumcars.pricing.PricingProfile;
import com.premiumcars.pricing.PricingProfileRepository;
import com.premiumcars.social.PostedChannels;

@Service
public class CarService {

    /**
     * false on a second server that shares this database only to run the automatic import (premium-cars-infra
     * "local-worker"): production keeps doing this job alone.
     */
    @org.springframework.beans.factory.annotation.Value("${app.background-jobs:true}")
    private boolean backgroundJobs = true;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CarService.class);

    /** Statuses visible on the public site. */
    public static final Set<CarStatus> PUBLIC_STATUSES = EnumSet.of(CarStatus.PUBLISHED, CarStatus.RESERVED);
    private static final int MAX_PAGE_SIZE = 48;

    private final CarRepository cars;
    private final CarImageRepository images;
    private final CarMapper mapper;
    private final ImageStorage storage;
    private final PricingProfileRepository profiles;
    private final PostedChannels postedChannels;
    private final OrderRepository orders;

    public CarService(CarRepository cars, CarImageRepository images, CarMapper mapper, ImageStorage storage,
                      PricingProfileRepository profiles, PostedChannels postedChannels, OrderRepository orders) {
        this.postedChannels = postedChannels;
        this.orders = orders;
        this.cars = cars;
        this.images = images;
        this.mapper = mapper;
        this.storage = storage;
        this.profiles = profiles;
    }

    // ---------------------------------------------------------------- price profiles

    public List<PricingProfile> pricingProfiles() {
        return profiles.findAll();
    }

    /**
     * Saves a site's price formula. It applies to cars imported from now on (and to a car whose price fields
     * change, or that is recalculated by hand); existing prices stay, since they may be posted already.
     */
    @Transactional
    public PricingProfile updatePricingProfile(PriceProfile id, PricingProfile values) {
        java.util.Set<java.math.BigDecimal> upTos = new java.util.HashSet<>();
        int open = 0;
        for (var row : values.dutyBrackets()) {
            if (row.fobUpTo() == null) {
                open++;
            } else if (!upTos.add(row.fobUpTo().stripTrailingZeros())) {
                throw new BadRequestException("The duty and VAT table has the FOB " + row.fobUpTo().toPlainString()
                        + " twice");
            }
        }
        if (open > 1) {
            throw new BadRequestException("The duty and VAT table can have only one row for every FOB above the others");
        }
        if (!profiles.update(id, values)) {
            throw new NotFoundException("Price profile not found: " + id);
        }
        return profiles.find(id).orElseThrow();
    }

    /**
     * Cars saved before prices were kept with their breakdown: keep their price, store the breakdown of today's
     * calculation next to it (the price itself does not change).
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void keepBreakdownsOfOlderCars() {
        if (!backgroundJobs) {
            return;
        }
        List<Car> older = cars.findWithoutPriceBreakdown();
        for (Car c : older) {
            PriceBreakdown b = mapper.breakdown(c.pricing(), c.specs());
            if (b != null && c.totalPriceEur() != null && b.totalEur().compareTo(c.totalPriceEur()) != 0) {
                log.info("Car {}: kept price {} € (today's calculation gives {} €)", c.id(), c.totalPriceEur(),
                        b.totalEur());
                b = withTotal(b, c.totalPriceEur());
            }
            cars.savePrice(c.id(), c.totalPriceEur() != null ? c.totalPriceEur() : b == null ? null : b.totalEur(), b);
        }
        if (!older.isEmpty()) {
            log.info("Stored the price breakdown of {} older car(s); their prices are unchanged", older.size());
        }
    }

    // ---------------------------------------------------------------- public

    @Transactional(readOnly = true)
    public PageResponse<CarSummary> searchPublic(CarFilter filter, String sort, int page, int size) {
        return search(filter, PUBLIC_STATUSES, CarSort.fromParam(sort), page, size);
    }

    /** The public cars posted to Instagram, the most recently posted first (the page in the Instagram profile). */
    @Transactional(readOnly = true)
    public PageResponse<CarSummary> instagramCars(int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        CarPage result = cars.searchInstagram(PUBLIC_STATUSES, p, s);
        return PageResponse.of(result.rows(), p, s, result.total(), mapper::toSummary);
    }

    /** The slug of the public car with this number: the short link "/k/{id}" of the posts. */
    @Transactional(readOnly = true)
    public String publicSlug(long id) {
        return cars.findPublicSlug(id).orElseThrow(() -> new NotFoundException("Car not found: " + id));
    }

    @Transactional(readOnly = true)
    public CarDetail getPublic(String slug) {
        Car car = cars.findBySlug(slug)
                .filter(Car::isPubliclyVisible)
                .orElseThrow(() -> new NotFoundException("Car not found: " + slug));
        return mapper.toDetail(car, images.findByCarId(car.id()));
    }

    /** A car with this slug is on the public site: the frontend asks before it answers for a car's page (404). */
    @Transactional(readOnly = true)
    public boolean isPublic(String slug) {
        return cars.existsPublic(slug);
    }

    @Transactional(readOnly = true)
    public FilterOptions filterOptions() {
        return new FilterOptions(cars.findMakes(PUBLIC_STATUSES), cars.findModels(PUBLIC_STATUSES),
                Arrays.asList(FuelType.values()),
                Arrays.asList(Transmission.values()), Arrays.asList(Origin.values()));
    }

    // ---------------------------------------------------------------- admin

    @Transactional(readOnly = true)
    /** The admin list; {@code q} matches the title, make, model and the source listing's URL or id. */
    public PageResponse<AdminCarSummary> searchAdmin(CarStatus status, String q, int page, int size) {
        return searchAdmin(status, q, null, CarSort.UPDATED, page, size);
    }

    /** The admin list: by status, text, source site, in the chosen order, a page at a time. */
    @Transactional(readOnly = true)
    public PageResponse<AdminCarSummary> searchAdmin(CarStatus status, String q, CarSource source, CarSort sort,
                                                     int page, int size) {
        return searchAdmin(status, q, source, null, sort, page, size);
    }

    /**
     * The admin list: by status, text (also a link to the car's page on our site, or its number), source site and
     * where the car was posted, in the chosen order, a page at a time; each row with where it was posted.
     */
    @Transactional(readOnly = true)
    public PageResponse<AdminCarSummary> searchAdmin(CarStatus status, String q, CarSource source,
                                                     PostedFilter posted, CarSort sort, int page, int size) {
        Set<CarStatus> statuses = status == null ? EnumSet.allOf(CarStatus.class) : EnumSet.of(status);
        var filter = new CarFilter(q, null, null, null, null, null, null, null, null, null, null);
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        CarPage result = cars.searchAdmin(filter, statuses, source, posted, sort, p, s);
        Map<Long, List<PostedChannels.Post>> posts = postedChannels
                .of(result.rows().stream().map(row -> row.car().id()).toList());
        return PageResponse.of(result.rows(), p, s, result.total(),
                row -> mapper.toAdminSummary(row, posts.getOrDefault(row.car().id(), List.of())));
    }

    /** How many cars the admin list's search and source match, in all and per status (the filter buttons). */
    @Transactional(readOnly = true)
    public AdminCarCounts adminCounts(String q, CarSource source) {
        return adminCounts(q, source, null);
    }

    /** The same, also by where the car was posted. */
    @Transactional(readOnly = true)
    public AdminCarCounts adminCounts(String q, CarSource source, PostedFilter posted) {
        var filter = new CarFilter(q, null, null, null, null, null, null, null, null, null, null);
        Map<CarStatus, Long> byStatus = cars.countAdminByStatus(filter, source, posted);
        return new AdminCarCounts(byStatus.values().stream().mapToLong(Long::longValue).sum(), byStatus);
    }

    @Transactional(readOnly = true)
    public AdminCar getAdmin(long id) {
        return loadAdmin(id);
    }

    @Transactional(readOnly = true)
    public Optional<AdminCar> findBySourceUrl(String sourceUrl) {
        return cars.findBySourceUrl(sourceUrl).map(this::toAdmin);
    }

    /**
     * The car of this listing: by its link, else by the listing's own id (the link changed at the source); then
     * the car takes the new link.
     */
    @Transactional
    public Optional<AdminCar> findListing(CarSource source, String sourceUrl, String sourceRef) {
        Optional<Car> byUrl = cars.findBySourceUrl(sourceUrl);
        if (byUrl.isPresent()) {
            return byUrl.map(this::toAdmin);
        }
        Optional<Car> byRef = cars.findBySourceRef(source, sourceRef);
        byRef.ifPresent(c -> cars.updateSourceUrl(c.id(), sourceUrl));
        return byRef.map(c -> loadAdmin(c.id()));
    }

    /** Creates a DRAFT from imported data. The slug needs the generated id, so it is set right after the insert. */
    @Transactional
    public AdminCar createDraft(ImportedCar data, CarSource source, String sourceUrl) {
        MakeNames.Name name = MakeNames.canonical(data.specs().make(), data.specs().model());
        CarSpecs specs = data.specs().toBuilder().make(name.make()).model(name.model()).build();
        PricingInputs pricing = PricingInputs.EMPTY.withSourcePrice(data.price(), data.currency())
                .withProfile(defaultProfile(source));
        PriceBreakdown price = mapper.breakdown(pricing, specs);
        long id = cars.insert("tmp-" + UUID.randomUUID(), CarStatus.DRAFT, source, sourceUrl,
                truncate(data.sourceRef(), 255), truncate(data.sourceLocation(), 100), specs, pricing,
                price == null ? null : price.totalEur());
        cars.savePrice(id, price == null ? null : price.totalEur(), price);
        cars.updateSlug(id, slugFor(specs, id));
        return loadAdmin(id);
    }

    @Transactional
    public AdminCar attachImages(long carId, List<NewCarImage> newImages) {
        find(carId);
        newImages.forEach(i -> images.append(carId, i.storagePath(), i.sourceUrl()));
        return loadAdmin(carId);
    }

    @Transactional
    public AdminCar update(long id, CarUpdateRequest r) {
        Car existing = find(id);
        CarSpecs specs = r.specs().toBuilder().build();
        PricingInputs pricing = r.pricing().profile() != null
                ? r.pricing() : r.pricing().withProfile(defaultProfile(existing.source()));
        if (samePricing(pricing, existing.pricing())
                && mapper.paysExtraSea(pricing, specs) == mapper.paysExtraSea(existing.pricing(), existing.specs())) {
            // other fields only: the price stays as it is (it may be posted already)
            cars.update(id, specs, pricing, existing.totalPriceEur());
        } else {
            PriceBreakdown price = mapper.breakdown(pricing, specs);
            cars.update(id, specs, pricing, price == null ? null : price.totalEur());
            cars.savePrice(id, price == null ? null : price.totalEur(), price);
        }
        if (existing.status() == CarStatus.DRAFT) {
            // Keep links of published cars stable (SEO, shared links); drafts may still be renamed.
            cars.updateSlug(id, slugFor(specs, id));
        }
        return loadAdmin(id);
    }

    @Transactional
    public AdminCar changeStatus(long id, CarStatus status) {
        find(id);
        cars.updateStatus(id, status);
        return loadAdmin(id);
    }

    /**
     * Deletes the car and its photos: the admin's own delete. A customer order of the car keeps its snapshot (its
     * car becomes null) and its stored photos: the files stay, listed in the order ({@code car_photos}), and go with
     * the order. Automatic deletes use {@link #deleteUnlessOrdered}.
     */
    @Transactional
    public void delete(long id) {
        find(id);
        List<CarImage> photos = images.findByCarId(id);
        List<String> stored = photos.stream().filter(i -> !i.linked()).map(CarImage::storagePath).toList();
        boolean ordered = orders.hasOrder(id);
        if (ordered) {
            orders.saveCarPhotosOfCar(id, stored);
        }
        cars.delete(id);
        if (!ordered) {
            stored.forEach(storage::delete);
        }
    }

    /**
     * The delete of the automatic paths (a listing gone, duplicates, a car without a price): a car with a customer
     * order, in any status, is never deleted by them.
     *
     * @return false when the car has an order and was kept
     */
    @Transactional
    public boolean deleteUnlessOrdered(long id) {
        if (orders.hasOrder(id)) {
            log.info("Car {} has a customer order: not deleted", id);
            return false;
        }
        delete(id);
        return true;
    }

    /** The car has a customer order, in any status (such a car is never deleted automatically). */
    @Transactional(readOnly = true)
    public boolean hasOrder(long id) {
        return orders.hasOrder(id);
    }

    /** Every car with a customer order, in any status. */
    @Transactional(readOnly = true)
    public Set<Long> orderedCarIds() {
        return orders.findOrderedCarIds();
    }

    @Transactional
    public AdminCar deleteImage(long carId, long imageId) {
        CarImage image = findImage(carId, imageId);
        images.delete(carId, imageId);
        if (!image.linked()) {
            storage.delete(image.storagePath());
        }
        return loadAdmin(carId);
    }

    @Transactional
    public AdminCar makeCover(long carId, long imageId) {
        findImage(carId, imageId);
        images.makeCover(carId, imageId);
        return loadAdmin(carId);
    }

    /** One car with today's exchange rate and its formula as it is now (the admin's explicit choice). */
    @Transactional
    public AdminCar recalculatePrice(long id) {
        Car c = find(id);
        PriceBreakdown b = mapper.breakdown(c.pricing(), c.specs());
        cars.savePrice(id, b == null ? null : b.totalEur(), b);
        log.info("Car {} recalculated by hand: {} € (was {} €)", id, b == null ? null : b.totalEur(), c.totalPriceEur());
        return loadAdmin(id);
    }

    // ---------------------------------------------------------------- helpers

    private PageResponse<CarSummary> search(CarFilter filter, Set<CarStatus> statuses, CarSort sort,
                                            int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        CarPage result = cars.search(filter, statuses, sort, p, s);
        return PageResponse.of(result.rows(), p, s, result.total(), mapper::toSummary);
    }

    private AdminCar loadAdmin(long id) {
        return toAdmin(find(id));
    }

    /** With the breakdown the price was calculated from (today's calculation only for a car without one). */
    private AdminCar toAdmin(Car c) {
        PriceBreakdown kept = cars.findPriceBreakdown(c.id()).orElseGet(() -> mapper.breakdown(c.pricing(), c.specs()));
        return mapper.toAdmin(c, images.findByCarId(c.id()), kept, orders.findOrderIdOfCar(c.id()).orElse(null));
    }

    /** Same values (amounts compared by value: 25000 equals 25000.00 from the database). */
    static boolean samePricing(PricingInputs a, PricingInputs b) {
        return sameAmount(a.sourcePrice(), b.sourcePrice())
                && java.util.Objects.equals(a.sourceCurrency(), b.sourceCurrency())
                && a.profile() == b.profile()
                && sameAmount(a.profitEur(), b.profitEur())
                && sameAmount(a.fixedTotalEur(), b.fixedTotalEur());
    }

    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static PriceBreakdown withTotal(PriceBreakdown b, BigDecimal total) {
        return b.withTotal(total);
    }

    private Car find(long id) {
        return cars.findById(id).orElseThrow(() -> new NotFoundException("Car not found: " + id));
    }

    private CarImage findImage(long carId, long imageId) {
        return images.find(carId, imageId)
                .orElseThrow(() -> new NotFoundException("Image not found: " + imageId));
    }

    /** Imported cars are priced with their site's formula; other cars get one chosen in the editor. */
    static PriceProfile defaultProfile(CarSource source) {
        return switch (source) {
            case AUTOHOME, GUAZI -> PriceProfile.AUTOHOME; // both sell cars in China, priced in USD
            case AUTOWINI -> PriceProfile.AUTOWINI;
            case AUTOTRADER_CA -> PriceProfile.AUTOTRADER_CA;
            case OTHER, MANUAL -> null;
        };
    }

    private static String slugFor(CarSpecs s, long id) {
        return Slugs.forCar(s.make(), s.model(), s.title(), s.year(), id);
    }

    private static String truncate(String s, int max) {
        return s == null ? null : (s.length() > max ? s.substring(0, max) : s);
    }
}
