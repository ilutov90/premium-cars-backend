package com.premiumcars.catalog.repo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.premiumcars.catalog.domain.CarFeature;
import com.premiumcars.catalog.domain.CarImage;
import com.premiumcars.catalog.domain.CarSort;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.CarStatus;
import com.premiumcars.catalog.domain.Drivetrain;
import com.premiumcars.catalog.domain.FuelType;
import com.premiumcars.catalog.domain.NewCarImage;
import com.premiumcars.catalog.domain.Origin;
import com.premiumcars.catalog.domain.PricingInputs;
import com.premiumcars.catalog.domain.SpecGroup;
import com.premiumcars.catalog.domain.Transmission;
import com.premiumcars.catalog.service.CarService;
import com.premiumcars.catalog.service.PriceRecalcService;
import com.premiumcars.catalog.service.SitemapService;
import com.premiumcars.catalog.web.dto.CarDtos.AdminCar;
import com.premiumcars.catalog.web.dto.CarDtos.CarSummary;
import com.premiumcars.catalog.web.dto.CarDtos.CarUpdateRequest;
import com.premiumcars.catalog.web.dto.CarFilter;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.delivery.DeliveredCarDtos.DeliveredCarRequest;
import com.premiumcars.delivery.DeliveredCarService;
import com.premiumcars.importing.ImportedCar;
import com.premiumcars.inquiry.Attribution;
import com.premiumcars.inquiry.Inquiry;
import com.premiumcars.inquiry.InquiryDtos.InquiryRequest;
import com.premiumcars.inquiry.InquiryService;
import com.premiumcars.carsbg.CarsBgCatalog;
import com.premiumcars.carsbg.CarsBgListing;
import com.premiumcars.carsbg.CarsBgRepository;
import com.premiumcars.carsbg.CarsBgService;
import com.premiumcars.marketplace.MarketplaceService;
import com.premiumcars.marketplace.ModelMatch;
import com.premiumcars.marketplace.Site;
import com.premiumcars.mobilebg.MobileBgCatalog;
import com.premiumcars.mobilebg.MobileBgListing;
import com.premiumcars.mobilebg.MobileBgRepository;
import com.premiumcars.social.PostSettings;
import com.premiumcars.social.PostSettingsRepository;
import com.premiumcars.social.PostTemplate;
import com.premiumcars.social.PostTemplateRepository;
import com.premiumcars.social.PublicContactController;
import com.premiumcars.social.ScheduledPost;
import com.premiumcars.social.ScheduledPostRepository;
import com.premiumcars.social.ScheduledPostService;
import com.premiumcars.social.LogoStyle;
import com.premiumcars.social.SiteLogo;
import com.premiumcars.social.SiteLogoController;
import com.premiumcars.social.SiteLogoRepository;
import com.premiumcars.social.SiteShareImageRepository;
import com.premiumcars.social.SocialNetwork;
import com.premiumcars.social.SocialPost;
import com.premiumcars.social.SocialPostRepository;
import com.premiumcars.social.SocialPublisher;
import com.premiumcars.social.TemplateKey;
import com.premiumcars.pricing.ExtraSeaModel;
import com.premiumcars.pricing.PriceProfile;
import com.premiumcars.pricing.PricingProfile;

/**
 * Runs the real SQL through Spring's JdbcClient and the PostgreSQL driver, against PostgreSQL 17 in Docker.
 * Liquibase creates the schema and the three demo cars. Skipped when Docker is not available.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class JdbcRepositoriesTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    CarService carService;

    @Autowired
    com.premiumcars.autoimport.AutoImportRunRepository autoImportRuns;

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbcClient;

    @Autowired
    com.premiumcars.inquiry.InquiryRepository inquiryRepository;

    @Autowired
    com.premiumcars.autoimport.RemovedReportRepository removedReport;

    @Autowired
    com.premiumcars.autoimport.AutoImportSettingsRepository autoImportSettings;

    @Autowired
    PriceRecalcRepository priceRecalcRuns;

    @Autowired
    CarRepository carRepository;

    @Autowired
    PriceRecalcService priceRecalc;

    @Autowired
    InquiryService inquiryService;

    @Autowired
    CarPhotoGapRepository photoGaps;

    @Autowired
    CarImageRepository carImages;

    @Autowired
    com.premiumcars.autoimport.AutoImportService autoImportService;

    @Autowired
    SocialPostRepository socialPosts;

    @Autowired
    SocialPublisher socialPublisher;

    @Autowired
    ScheduledPostRepository scheduledPosts;

    @Autowired
    PostTemplateRepository templates;

    @Autowired
    MobileBgRepository mobileBg;

    @Autowired
    CarsBgRepository carsBgRepo;

    @Autowired
    CarsBgService carsBg;

    @Autowired
    MarketplaceService marketplace;

    @Autowired
    com.premiumcars.social.PostedChannels postedChannels;

    @Autowired
    PostSettingsRepository postSettings;

    @Autowired
    SiteLogoRepository siteLogo;

    @Autowired
    SiteLogoController siteLogoController;

    @Autowired
    SitemapService sitemapService;

    @Autowired
    SiteShareImageRepository siteShareImage;

    @Autowired
    PublicContactController publicContact;

    @Autowired
    DeliveredCarService deliveredCars;

    @Autowired
    com.premiumcars.order.OrderService orderService;
    @Autowired
    com.premiumcars.media.ImageStorage photoStorage;

    @Autowired
    com.premiumcars.order.OrderRepository orderRepository;

    @Autowired
    com.premiumcars.order.OrderDocumentRepository orderDocuments;

    @Autowired
    com.premiumcars.order.OrderPhotoKeeper orderPhotoKeeper;

    @Test
    void publicCatalogSortsWithNullsLast() {
        // The original bug: sorting crashed with "Null Precedence ... not yet supported" under JPA.
        for (String sort : new String[]{null, "price_asc", "price_desc", "year_desc", "mileage_asc"}) {
            var page = carService.searchPublic(null, sort, 0, 12);
            assertThat(page.items()).isNotEmpty();
            assertThat(page.items()).allMatch(c -> c.status() == CarStatus.PUBLISHED || c.status() == CarStatus.RESERVED);
        }
        var cheapestFirst = carService.searchPublic(null, "price_asc", 0, 12).items().stream()
                .map(CarSummary::totalPriceEur).toList();
        assertThat(cheapestFirst).isSortedAccordingTo(BigDecimal::compareTo);
    }

    @Test
    void filtersAndPaging() {
        var electric = new CarFilter(null, null, null, FuelType.ELECTRIC, null, null, null, null, null, null, null);
        assertThat(carService.searchPublic(electric, null, 0, 12).items())
                .extracting(CarSummary::make).containsOnly("BYD");

        // the model filter: the models offered for a make are the public cars' own
        var options = carService.filterOptions();
        String make = options.makes().getFirst();
        assertThat(options.models()).containsKey(make);
        String model = options.models().get(make).getFirst();
        var oneModel = new CarFilter(null, make.toUpperCase(), model.toLowerCase(), null, null, null, null, null,
                null, null, null);
        assertThat(carService.searchPublic(oneModel, null, 0, 12).items()).isNotEmpty()
                .allSatisfy(c -> assertThat(c.model()).isEqualToIgnoringCase(model));

        var page = carService.searchPublic(null, null, 0, 1);
        assertThat(page.size()).isEqualTo(1);
        assertThat(page.totalPages()).isEqualTo((int) page.totalItems());
    }

    @Test
    void draftLifecycleWithImages() {
        String url = "https://global.autohome.com.cn/en/test/" + UUID.randomUUID();
        CarSpecs importedSpecs = CarSpecs.builder()
                .title("BMW X3 2022 xDrive30i").make("BMW").model("X3").year(2022).mileageKm(30_000)
                .transmission(Transmission.AUTOMATIC).extraSpecs(Map.of("Drive", "AWD"))
                .sheet(List.of(new SpecGroup("Engine", List.of(new SpecGroup.Item("Maximum horsepower (Ps)", "292"))),
                        new SpecGroup("Seat Features", List.of(new SpecGroup.Item("Front Seat Features", "Heating"),
                                new SpecGroup.Item("Paddle Shifters", null))),
                        new SpecGroup("Empty", List.of())))
                .build();
        var imported = new ImportedCar("123456", "xian", importedSpecs, new BigDecimal("20000"), "USD",
                List.of(), List.of());

        AdminCar draft = carService.createDraft(imported, CarSource.AUTOHOME, url);
        assertThat(draft.status()).isEqualTo(CarStatus.DRAFT);
        assertThat(draft.slug()).isEqualTo("bmw-x3-2022-" + draft.id());
        assertThat(draft.specs().extraSpecs()).containsEntry("Drive", "AWD");
        assertThat(draft.specs().sheet()).extracting(SpecGroup::name).containsExactly("Engine", "Seat Features");
        assertThat(draft.specs().sheet().get(1).items()).containsExactly(
                new SpecGroup.Item("Front Seat Features", "Heating"), new SpecGroup.Item("Paddle Shifters", ""));
        assertThat(draft.sourceLocation()).isEqualTo("xian");
        // 20000 USD * 0.86 = 17200 EUR; autohome: + 2000 sea + 1600 land + 500 commission
        // + 20 % of (17200 + 2000) = 3840 + markup 1000 (FOB up to 25 000) = 26140
        assertThat(draft.pricing().profile()).isEqualTo(PriceProfile.AUTOHOME);
        assertThat(draft.price().totalEur()).isEqualByComparingTo("26140");
        assertThat(draft.price().dutyVatEur()).isEqualByComparingTo("3840");
        assertThat(carService.findBySourceUrl(url)).isPresent();

        // drafts are not public
        assertThatThrownBy(() -> carService.getPublic(draft.slug())).isInstanceOf(NotFoundException.class);

        AdminCar withImages = carService.attachImages(draft.id(), List.of(
                new NewCarImage("cars/test/a.jpg", null),
                new NewCarImage("cars/test/b.jpg", null),
                new NewCarImage("cars/test/c.jpg", "https://cdn.example.com/c.jpg"),
                new NewCarImage(null, "https://cdn.example.com/d.jpg"))); // linked: shown from the source
        assertThat(withImages.images()).extracting(i -> i.position()).containsExactly(0, 1, 2, 3);
        assertThat(withImages.images().get(3).linked()).isTrue();
        assertThat(withImages.images().get(3).url()).isEqualTo("https://cdn.example.com/d.jpg");
        assertThat(withImages.images().get(0).url()).endsWith("cars/test/a.jpg");
        assertThat(withImages.images().get(3).fileUrl())
                .isEqualTo("/media/photo/" + withImages.images().get(3).id());

        // stored photos of a site that now links them: linked one by one (StoredPhotoLinker)
        assertThat(carImages.findStored(List.of("AUTOHOME"))).extracting(CarImage::id)
                .contains(withImages.images().get(2).id())
                .doesNotContain(withImages.images().get(0).id(), withImages.images().get(3).id()); // no URL / linked
        assertThat(carImages.findStored(List.of("AUTOWINI"))).extracting(CarImage::carId).doesNotContain(draft.id());
        carImages.link(withImages.images().get(2).id(), "https://cdn.example.com/c-large.jpg");
        assertThat(carImages.findById(withImages.images().get(2).id()).orElseThrow())
                .satisfies(i -> assertThat(i.linked()).isTrue())
                .extracting(CarImage::sourceUrl).isEqualTo("https://cdn.example.com/c-large.jpg");

        long third = withImages.images().get(2).id();
        AdminCar covered = carService.makeCover(draft.id(), third);
        assertThat(covered.images().getFirst().id()).isEqualTo(third);

        AdminCar fewer = carService.deleteImage(draft.id(), withImages.images().getFirst().id());
        assertThat(fewer.images()).extracting(i -> i.position()).containsExactly(0, 1, 2);

        CarSpecs edited = draft.specs().toBuilder()
                .title("BMW X3 xDrive30i M Sport").trim("  M Sport ").mileageKm(31_000)
                .fuelType(FuelType.PLUGIN_HYBRID).drivetrain(Drivetrain.AWD).engineCc(1998).powerHp(292)
                .batteryKwh(new BigDecimal("19.7")).electricRangeKm(88).rangeStandard("WLTP").motorPowerKw(80)
                .batteryHealthPct(93).bodyType("SUV").seats(5).doors(5).curbWeightKg(2190).dimensions("4708 × 1891 × 1676")
                .color(" ").euroStandard(6)
                .extraSpecs(Map.of("Drive", "AWD", "Seats", "5"))
                .features(List.of(CarFeature.NAVIGATION, CarFeature.ABS, CarFeature.NAVIGATION))
                .sheet(null) // the admin panel does not send the imported sheet
                .build();
        var update = new CarUpdateRequest(edited,
                new PricingInputs(new BigDecimal("21000"), "usd", null, null, null));
        AdminCar updated = carService.update(draft.id(), update);
        assertThat(updated.pricing().sourceCurrency()).isEqualTo("USD");
        assertThat(updated.pricing().profile()).isEqualTo(PriceProfile.AUTOHOME); // null = keep the site's formula
        assertThat(updated.price().totalEur()).isEqualByComparingTo("27172"); // 18060 + 2000 + 1600 + 500 + 4012 + 1000
        assertThat(updated.slug()).isEqualTo("bmw-x3-2022-" + draft.id());
        CarSpecs saved = updated.specs();
        assertThat(saved.trim()).isEqualTo("M Sport");
        assertThat(saved.color()).isNull();
        assertThat(saved.fuelType()).isEqualTo(FuelType.PLUGIN_HYBRID);
        assertThat(saved.drivetrain()).isEqualTo(Drivetrain.AWD);
        assertThat(saved.batteryKwh()).isEqualByComparingTo("19.7");
        assertThat(saved.electricRangeKm()).isEqualTo(88);
        assertThat(saved.rangeStandard()).isEqualTo("WLTP");
        assertThat(saved.motorPowerKw()).isEqualTo(80);
        assertThat(saved.batteryHealthPct()).isEqualTo(93);
        assertThat(saved.engineCc()).isEqualTo(1998);
        assertThat(saved.seats()).isEqualTo(5);
        assertThat(saved.curbWeightKg()).isEqualTo(2190);
        assertThat(saved.extraSpecs()).containsExactly(Map.entry("Drive", "AWD"), Map.entry("Seats", "5"));
        assertThat(saved.euroStandard()).isEqualTo(6);
        assertThat(saved.features()).containsExactly(CarFeature.ABS, CarFeature.NAVIGATION); // form order, no duplicates
        assertThat(saved.sheet()).isEqualTo(draft.specs().sheet()); // saving keeps the imported sheet

        AdminCar published = carService.changeStatus(draft.id(), CarStatus.PUBLISHED);
        assertThat(published.publishedAt()).isNotNull();
        var publicCar = carService.getPublic(published.slug());
        assertThat(publicCar.imageUrls()).hasSize(3).contains("https://cdn.example.com/d.jpg");
        assertThat(publicCar.priceEur()).isEqualByComparingTo("27172");
        assertThat(publicCar.specs().batteryKwh()).isEqualByComparingTo("19.7");
        assertThat(publicCar.specs().sheet()).hasSize(2);
        assertThat(carService.searchPublic(null, null, 0, 48).items())
                .anySatisfy(c -> assertThat(c.electricRangeKm()).isEqualTo(88));
        // the card's photos: the same as the car page's, in order, the cover first (stored and linked alike)
        assertThat(carService.searchPublic(null, null, 0, 48).items())
                .filteredOn(c -> c.id().equals(published.id())).singleElement()
                .satisfies(c -> assertThat(c.imageUrls()).containsExactlyElementsOf(publicCar.imageUrls()))
                .satisfies(c -> assertThat(c.coverImageUrl()).isEqualTo(publicCar.imageUrls().getFirst()));
        assertThat(carService.changeStatus(draft.id(), CarStatus.RESERVED).publishedAt())
                .isEqualTo(published.publishedAt());

        var inquiry = inquiryService.create(new InquiryRequest("Ivan", "0888123456", null, "Hello", draft.id(), null, true, null));
        assertThat(inquiry.id()).isNotNull();
        var list = inquiryService.list(Inquiry.Status.NEW, 0, 50);
        assertThat(list.items()).anySatisfy(i -> assertThat(i.carTitle()).isEqualTo("BMW X3 xDrive30i M Sport"));
        assertThat(inquiryService.changeStatus(inquiry.id(), Inquiry.Status.CONTACTED).status())
                .isEqualTo(Inquiry.Status.CONTACTED);

        carService.delete(draft.id());
        assertThatThrownBy(() -> carService.getAdmin(draft.id())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void testCarPhotoGap_NotedFailedCompleted_CountsAndTurns() {
        AdminCar car = carService.createDraft(new ImportedCar("ICP1", null,
                CarSpecs.builder().title("Kia Gap").build(), new BigDecimal("9000"), "EUR", List.of(), List.of()),
                CarSource.AUTOWINI, "https://www.autowini.com/test/" + UUID.randomUUID());
        var before = photoGaps.counts(CarSource.AUTOWINI);

        photoGaps.note(car.id(), 60);
        assertThat(photoGaps.due(CarSource.AUTOWINI, 1000)).anyMatch(d -> d.carId() == car.id());
        for (int i = 0; i < 3; i++) {
            photoGaps.failed(car.id(), null, "refused", java.time.Instant.now().plusSeconds(3600));
        }

        assertThat(photoGaps.due(CarSource.AUTOWINI, 1000)).noneMatch(d -> d.carId() == car.id());
        assertThat(photoGaps.counts(CarSource.AUTOWINI)).isEqualTo(new CarPhotoGapRepository.Counts(
                before.waiting() + 1, before.stuck() + 1, before.completed()));
        assertThat(photoGaps.page(CarSource.AUTOWINI, 0, 100)).filteredOn(g -> g.carId() == car.id()).singleElement()
                .satisfies(g -> {
                    assertThat(g.photos()).isZero();
                    assertThat(g.total()).isEqualTo(60);
                    assertThat(g.attempts()).isEqualTo(3);
                    assertThat(g.lastError()).isEqualTo("refused");
                });

        photoGaps.completed(car.id(), 60);
        assertThat(photoGaps.counts(CarSource.AUTOWINI).completed()).isEqualTo(before.completed() + 1);
        carService.delete(car.id());
        assertThat(photoGaps.counts(CarSource.AUTOWINI)).isEqualTo(before);
    }

    @Test
    void pricesAreKeptUntilTheCarsOwnPriceChanges() {
        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("IC1", null, CarSpecs.builder().title("Kia K5 2021").build(),
                new BigDecimal("25000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);
        // 25000 + 1200 sea + 1600 land + 500 commission + duty and VAT 3400 (the 25 000 row) + markup 1000 (up to 25 000)
        assertThat(car.price().totalEur()).isEqualByComparingTo("32700");
        assertThat(car.price().dutyVatEur()).isEqualByComparingTo("3400");
        assertThat(car.price().dutyVatTable()).isTrue();
        assertThat(car.price().eurPerUnit()).isEqualByComparingTo("1");

        PricingProfile original = carService.pricingProfiles().stream()
                .filter(p -> p.id() == PriceProfile.AUTOWINI).findFirst().orElseThrow();
        try {
            // the duty and VAT table: seeded by 030, saved whole, one FOB once
            assertThat(original.dutyBrackets()).hasSize(22).last()
                    .satisfies(r -> assertThat(r.fobUpTo()).isNull())
                    .satisfies(r -> assertThat(r.dutyVat()).isEqualByComparingTo("4000"));
            var twice = new java.util.ArrayList<>(original.dutyBrackets());
            twice.add(new com.premiumcars.pricing.DutyBracket(new BigDecimal("10000.00"), BigDecimal.ONE));
            assertThatThrownBy(() -> carService.updatePricingProfile(PriceProfile.AUTOWINI,
                    original.withBrackets(twice))).isInstanceOf(BadRequestException.class);

            carService.updatePricingProfile(PriceProfile.AUTOWINI, withSeaAndMarkup(original, "1300", "1200"));
            assertThat(carService.pricingProfiles().stream().filter(p -> p.id() == PriceProfile.AUTOWINI)
                    .findFirst().orElseThrow().dutyBrackets()).isEqualTo(original.dutyBrackets());
            // a new formula does not touch existing prices (they may be posted already)
            assertThat(carRepository.findById(car.id()).orElseThrow().totalPriceEur()).isEqualByComparingTo("32700");
            assertThat(carService.getAdmin(car.id()).price().seaFreightEur()).isEqualByComparingTo("1200");

            // saving other fields keeps the price, also with amounts written differently (25000 vs 25000.00)
            var renamed = carService.update(car.id(), new CarUpdateRequest(
                    car.specs().toBuilder().title("Kia K5 2021 GT").build(),
                    new PricingInputs(new BigDecimal("25000.0"), "EUR", PriceProfile.AUTOWINI, null, null)));
            assertThat(renamed.price().totalEur()).isEqualByComparingTo("32700");

            // changing the car's own price fields recalculates it, with today's formula
            var withProfit = carService.update(car.id(), new CarUpdateRequest(car.specs(),
                    new PricingInputs(new BigDecimal("25000"), "EUR", null, new BigDecimal("4000"), null)));
            assertThat(withProfit.price().totalEur()).isEqualByComparingTo("35800"); // 25000 + 1300 + 1600 + 500 + 3400 + 4000

            // recalculating by hand: today's rate and formula
            var back = carService.update(car.id(), new CarUpdateRequest(car.specs(),
                    new PricingInputs(new BigDecimal("25000"), "EUR", null, null, null)));
            assertThat(back.price().totalEur()).isEqualByComparingTo("33000"); // 25000 + 1300 + 1600 + 500 + 3400 + 1200
            assertThat(carService.recalculatePrice(car.id()).price().totalEur()).isEqualByComparingTo("33000");

            var fixed = carService.update(car.id(), new CarUpdateRequest(car.specs(),
                    new PricingInputs(new BigDecimal("25000"), "EUR", null, null, new BigDecimal("29990"))));
            assertThat(fixed.price().totalEur()).isEqualByComparingTo("29990");
            assertThat(fixed.pricing().fixedTotalEur()).isEqualByComparingTo("29990");
        } finally {
            carService.updatePricingProfile(PriceProfile.AUTOWINI, original);
            carService.delete(car.id());
        }
    }

    @Test
    void adminListShowsAndFindsTheSourceListing() {
        String ref = "IC" + UUID.randomUUID().toString().substring(0, 8);
        String url = "https://www.autowini.com/goods/detail?listingId=" + ref;
        var imported = new ImportedCar(ref, null, CarSpecs.builder().title("Hyundai Tucson 2023").build(),
                new BigDecimal("20000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);

        var byLink = carService.searchAdmin(null, url, 0, 10).items();
        assertThat(byLink).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(car.id());
            assertThat(row.source()).isEqualTo(CarSource.AUTOWINI);
            assertThat(row.sourceRef()).isEqualTo(ref);
            assertThat(row.sourceUrl()).isEqualTo(url);
        });
        assertThat(carService.searchAdmin(null, ref.toLowerCase(), 0, 10).items()).hasSize(1);

        // by source site, with the counts per status for the filter buttons
        assertThat(carService.searchAdmin(null, ref, CarSource.AUTOWINI, CarSort.PRICE_DESC, 0, 10).items())
                .hasSize(1);
        assertThat(carService.searchAdmin(null, ref, CarSource.GUAZI, CarSort.UPDATED, 0, 10).items()).isEmpty();
        var counts = carService.adminCounts(ref, null);
        assertThat(counts.total()).isEqualTo(1);
        assertThat(counts.byStatus()).containsEntry(CarStatus.DRAFT, 1L);
        assertThat(carService.adminCounts(null, null).total())
                .isEqualTo(carService.searchAdmin(null, null, 0, 1).totalItems());

        carService.delete(car.id());
    }

    @Test
    void testUpdateNames_CarImportedAsCarWithoutMake_IsNamedOnceAndNoLongerListed() {
        String ref = "IC" + UUID.randomUUID().toString().substring(0, 8);
        String url = "https://www.autowini.com/Cars/" + ref + "/cars-detail";
        var imported = new ImportedCar(ref, null, CarSpecs.builder().model("Grandeur").build(),
                new BigDecimal("8000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);

        assertThat(carRepository.findUnnamed(CarSource.AUTOWINI))
                .anySatisfy(u -> {
                    assertThat(u.id()).isEqualTo(car.id());
                    assertThat(u.sourceUrl()).isEqualTo(url);
                    assertThat(u.model()).isEqualTo("Grandeur");
                    assertThat(u.status()).isEqualTo(CarStatus.DRAFT);
                });
        assertThat(carRepository.updateNames(car.id(), "Hyundai Grandeur IG 2.4 Modern", "Hyundai", "Grandeur",
                "2.4 Modern")).isTrue();
        assertThat(carRepository.updateNames(car.id(), "Other", "Other", "Other", null)).isFalse();

        var specs = carService.getAdmin(car.id()).specs();
        assertThat(specs.title()).isEqualTo("Hyundai Grandeur IG 2.4 Modern");
        assertThat(specs.make()).isEqualTo("Hyundai");
        assertThat(specs.trim()).isEqualTo("2.4 Modern");
        assertThat(carRepository.findUnnamed(CarSource.AUTOWINI)).noneMatch(u -> u.id() == car.id());

        carService.delete(car.id());
    }

    @Test
    void testPublicSlug_draftThenPublished_foundOnlyWhenPublic() {
        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("SL1", null, CarSpecs.builder().title("Kia Sportage 2024").build(),
                new BigDecimal("20000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);

        assertThatThrownBy(() -> carService.publicSlug(car.id())).isInstanceOf(NotFoundException.class);

        carService.changeStatus(car.id(), CarStatus.PUBLISHED);

        assertThat(carService.publicSlug(car.id())).isEqualTo(car.slug());

        carService.delete(car.id());
    }

    @Test
    void socialPostsAreRecordedPerCarAndGoWithTheCar() {
        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("IC2", null, CarSpecs.builder().title("Kia Sportage 2024").build(),
                new BigDecimal("20000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);

        socialPosts.insert(car.id(), SocialNetwork.FACEBOOK, "PAGE_1", "https://www.facebook.com/PAGE_1", 10);
        socialPosts.insert(car.id(), SocialNetwork.INSTAGRAM, "media1", null, 8);
        socialPosts.insert(car.id(), SocialNetwork.VIBER, "5491", null, 6);
        assertThat(socialPublisher.posts(car.id())).extracting(SocialPost::network)
                .containsExactlyInAnyOrder(SocialNetwork.FACEBOOK, SocialNetwork.INSTAGRAM, SocialNetwork.VIBER);

        // a car without photos cannot be published (checked before any network call)
        assertThatThrownBy(() -> socialPublisher.publish(car.id(), SocialNetwork.FACEBOOK, "text"))
                .hasMessageContaining("no photos");
        // only the car's own photos can be picked
        assertThatThrownBy(() -> socialPublisher.publish(car.id(), SocialNetwork.VIBER, "text", List.of(-1L)))
                .hasMessageContaining("is not a photo of car");

        carService.delete(car.id());
        assertThat(socialPosts.findByCarId(car.id())).isEmpty();
    }

    @Test
    void testScheduledPostInsert_LinkOnlyFlag_RoundTrips() {
        var imported = new ImportedCar("IC3L", null, CarSpecs.builder().title("Kia Link").build(),
                new BigDecimal("15526"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI,
                "https://www.autowini.com/test/" + UUID.randomUUID());
        var at = java.time.Instant.now().plusSeconds(3600);

        ScheduledPost link = scheduledPosts.insert(car.id(), SocialNetwork.VIBER, "link", List.of(), at, "admin", true,
                null);
        ScheduledPost withLink = scheduledPosts.insert(car.id(), SocialNetwork.VIBER, "price", List.of(), at, "admin",
                true, "https://x.bg/cars/a");
        ScheduledPost plain = scheduledPosts.insert(car.id(), SocialNetwork.VIBER, "text", List.of(), at, "admin");

        assertThat(link.linkOnly()).isTrue();
        assertThat(scheduledPosts.findById(link.id()).orElseThrow().linkOnly()).isTrue();
        assertThat(plain.linkOnly()).isFalse();
        assertThat(link.linkUrl()).isNull();
        assertThat(scheduledPosts.findById(withLink.id()).orElseThrow().linkUrl()).isEqualTo("https://x.bg/cars/a");
    }

    @Test
    void scheduledPostsAreClaimedOnceAndGoWithTheCar() {
        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("IC3", null, CarSpecs.builder().title("Hyundai Santa Fe 2021").build(),
                new BigDecimal("15526"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);
        var now = java.time.Instant.now();

        ScheduledPost due = scheduledPosts.insert(car.id(), SocialNetwork.VIBER, "Viber text", List.of(3L, 1L, 2L),
                now.minusSeconds(5), "admin");
        ScheduledPost later = scheduledPosts.insert(car.id(), SocialNetwork.FACEBOOK, "FB text", null,
                now.plusSeconds(3600), "admin");
        assertThat(due.imageIds()).containsExactly(3L, 1L, 2L);
        assertThat(due.carTitle()).isEqualTo("Hyundai Santa Fe 2021");
        assertThat(later.imageIds()).isEmpty();
        assertThat(due.status()).isEqualTo(ScheduledPost.Status.SCHEDULED);

        // only the due one is taken, and only once
        List<ScheduledPost> claimed = scheduledPosts.claimDue(5);
        assertThat(claimed).extracting(ScheduledPost::id).containsExactly(due.id());
        assertThat(claimed.getFirst().status()).isEqualTo(ScheduledPost.Status.PUBLISHING);
        assertThat(claimed.getFirst().attempts()).isEqualTo(1);
        assertThat(scheduledPosts.claimDue(5)).isEmpty();

        // publishing now: one post is taken by its id, once
        ScheduledPost immediate = scheduledPosts.insert(car.id(), SocialNetwork.FACEBOOK, "now", null,
                java.time.Instant.now(), "admin");
        assertThat(scheduledPosts.claim(immediate.id())).get().extracting(ScheduledPost::status)
                .isEqualTo(ScheduledPost.Status.PUBLISHING);
        assertThat(scheduledPosts.claim(immediate.id())).isEmpty();
        scheduledPosts.markFailed(immediate.id(), "test");

        // a post being published cannot be cancelled; a waiting one can
        assertThat(scheduledPosts.cancel(due.id())).isFalse();
        assertThat(scheduledPosts.cancel(later.id())).isTrue();
        assertThat(scheduledPosts.cancel(later.id())).isFalse();

        SocialPost posted = socialPosts.insert(car.id(), SocialNetwork.VIBER, "5492", null, 3);
        scheduledPosts.markPublished(due.id(), posted.id());
        assertThat(scheduledPosts.findById(due.id()).orElseThrow())
                .extracting(ScheduledPost::status, ScheduledPost::socialPostId)
                .containsExactly(ScheduledPost.Status.PUBLISHED, posted.id());
        assertThat(scheduledPosts.findByCarId(car.id())).hasSize(3);
        assertThat(scheduledPosts.findUpcomingAndRecent(now.minusSeconds(3600)))
                .extracting(ScheduledPost::id).contains(due.id(), later.id());

        // a post left PUBLISHING by a restart becomes FAILED, not published twice
        ScheduledPost interrupted = scheduledPosts.insert(car.id(), SocialNetwork.INSTAGRAM, "IG", null,
                now.minusSeconds(5), "admin");
        assertThat(scheduledPosts.claimDue(5)).extracting(ScheduledPost::id).containsExactly(interrupted.id());
        assertThat(scheduledPosts.failInterrupted(java.time.Instant.now().plusSeconds(1))).isEqualTo(1);
        assertThat(scheduledPosts.findById(interrupted.id()).orElseThrow().status())
                .isEqualTo(ScheduledPost.Status.FAILED);

        carService.delete(car.id());
        assertThat(scheduledPosts.findByCarId(car.id())).isEmpty();
    }

    @Test
    void testFindPostedAfter_PostsOfOneNetworkAfterTheTime_LatestOneOnly() {
        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("IC5", null, CarSpecs.builder().title("Kia K5 2022").build(),
                new BigDecimal("14000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);
        var before = java.time.Instant.now().minusSeconds(60);
        SocialPost byHand = socialPosts.insert(car.id(), SocialNetwork.FACEBOOK, "PAGE_A", null, 1);
        SocialPost latest = socialPosts.insert(car.id(), SocialNetwork.FACEBOOK, "PAGE_B", null, 1);

        assertThat(socialPosts.findPostedAfter(car.id(), SocialNetwork.FACEBOOK, before))
                .map(SocialPost::id).contains(latest.id());
        assertThat(socialPosts.findPostedAfter(car.id(), SocialNetwork.VIBER, before)).isEmpty();
        assertThat(socialPosts.findPostedAfter(car.id(), SocialNetwork.FACEBOOK,
                java.time.Instant.now().plusSeconds(60))).isEmpty();

        ScheduledPost planned = scheduledPosts.insert(car.id(), SocialNetwork.FACEBOOK, "planned", List.of(),
                java.time.Instant.now().plusSeconds(600), "admin");
        scheduledPosts.markPublished(planned.id(), latest.id());
        assertThat(socialPosts.findPostedAfter(car.id(), SocialNetwork.FACEBOOK, before))
                .map(SocialPost::id).contains(byHand.id());
    }

    @Test
    void aPublicationRecordsOnePostPerNetworkInOrder() {
        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("IC4", null, CarSpecs.builder().title("Kia K5 2022").build(),
                new BigDecimal("14000"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);
        var at = java.time.Instant.now().plusSeconds(600);

        List<ScheduledPost> posts = scheduledPosts.insertAll(car.id(), List.of(
                        new ScheduledPostService.Draft(SocialNetwork.FACEBOOK, "shared"),
                        new ScheduledPostService.Draft(SocialNetwork.INSTAGRAM, "shared"),
                        new ScheduledPostService.Draft(SocialNetwork.VIBER, "viber")),
                List.of(2L, 1L), at, "admin");

        assertThat(posts).extracting(ScheduledPost::network)
                .containsExactly(SocialNetwork.FACEBOOK, SocialNetwork.INSTAGRAM, SocialNetwork.VIBER);
        assertThat(posts).extracting(ScheduledPost::body).containsExactly("shared", "shared", "viber");
        assertThat(posts).allSatisfy(p -> {
            assertThat(p.imageIds()).containsExactly(2L, 1L);
            assertThat(p.status()).isEqualTo(ScheduledPost.Status.SCHEDULED);
        });
        assertThat(scheduledPosts.findByCarId(car.id())).hasSize(3);
    }

    @Test
    void mobileBgListsAndListings() {
        assertThat(mobileBg.catalog()).isNotNull();
        var brands = List.of(new MobileBgCatalog.Brand("Hyundai", List.of("Santa Fe", "Tucson")),
                new MobileBgCatalog.Brand("Mercedes-Benz", List.of("E 300")));
        var catalog = new MobileBgCatalog(brands, Map.of("f17", List.of(new MobileBgCatalog.Option("Сив", "Сив"))),
                List.of(new MobileBgCatalog.Extra("f70", "Климатик")), java.time.Instant.parse("2026-10-24T10:00:00Z"));
        mobileBg.saveCatalog(catalog, "admin");
        MobileBgCatalog read = mobileBg.catalog();
        assertThat(read.brands()).extracting(MobileBgCatalog.Brand::name).containsExactly("Hyundai", "Mercedes-Benz");
        assertThat(read.brands().getFirst().models()).containsExactly("Santa Fe", "Tucson");
        assertThat(read.options("f17")).containsExactly(new MobileBgCatalog.Option("Сив", "Сив"));
        assertThat(read.extras()).containsExactly(new MobileBgCatalog.Extra("f70", "Климатик"));
        assertThat(read.capturedAt()).isEqualTo(java.time.Instant.parse("2026-10-24T10:00:00Z"));

        String url = "https://www.autowini.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("IC9", null, CarSpecs.builder().title("Hyundai Santa Fe 2021").make("Hyundai")
                .model("SantaFe").year(2021).build(), new BigDecimal("18594"), "EUR", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOWINI, url);
        assertThat(mobileBg.listing(car.id())).isEmpty();
        mobileBg.saveListing(car.id(), "11792827040577366", "https://www.mobile.bg/obiava-11792827040577366-x",
                java.time.Instant.parse("2026-10-24T11:00:00Z"), "admin");
        MobileBgListing listing = mobileBg.saveListing(car.id(), "2", null,
                java.time.Instant.parse("2026-10-24T12:00:00Z"), "maria"); // posted again: the last one wins
        assertThat(listing.listingId()).isEqualTo("2");
        assertThat(listing.url()).isNull();
        assertThat(listing.publishedBy()).isEqualTo("maria");
        carService.delete(car.id());
        assertThat(mobileBg.listing(car.id())).isEmpty(); // goes with the car
    }

    @Test
    void carsBgFormMappingsAndListings() {
        carsBgRepo.saveCatalog(new CarsBgCatalog(List.of(new CarsBgCatalog.Brand("161", "Geely", List.of(
                new CarsBgCatalog.Model("7001", "EX5"), new CarsBgCatalog.Model("7002", "Monjaro")))),
                java.time.Instant.parse("2026-10-30T10:00:00Z")), "admin");

        String url = "https://en.guazi.com/test/" + UUID.randomUUID();
        var imported = new ImportedCar("G1", null, CarSpecs.builder().title("Geely Galaxy E5 2025")
                .make("Geely Galaxy").model("E5").year(2025).build(), new BigDecimal("15000"), "USD", List.of(),
                List.of());
        AdminCar car = carService.createDraft(imported, CarSource.GUAZI, url);
        assertThat(car.specs().make()).isEqualTo("Geely"); // one name per make
        assertThat(car.specs().model()).isEqualTo("Galaxy E5");

        var row = marketplace.overview().rows().stream()
                .filter(r -> r.make().equals("Geely") && r.model().equals("Galaxy E5")).findFirst().orElseThrow();
        assertThat(row.cars()).isGreaterThanOrEqualTo(1);
        assertThat(row.sites().get(Site.CARS_BG).status()).isEqualTo(ModelMatch.Status.SUGGESTED);
        assertThat(row.sites().get(Site.CARS_BG).model()).isEqualTo("EX5");

        marketplace.choose(Site.CARS_BG, "Geely", "Galaxy E5", "ex5", false, "admin");
        var form = carsBg.form(car.id());
        assertThat(form.match()).isEqualTo(ModelMatch.Status.MANUAL);
        assertThat(form.draft().brandId()).isEqualTo("161");
        assertThat(form.draft().modelId()).isEqualTo("7001");
        assertThat(form.listing()).isNull();
        assertThatThrownBy(() -> marketplace.choose(Site.CARS_BG, "Geely", "Galaxy E5", "Atto2", false, "admin"))
                .isInstanceOf(BadRequestException.class); // only models of the matched make

        marketplace.choose(Site.CARS_BG, "Geely", "Galaxy E5", null, true, "admin");
        assertThat(carsBg.form(car.id()).match()).isEqualTo(ModelMatch.Status.UNAVAILABLE);
        marketplace.reset(Site.CARS_BG, "Geely", "Galaxy E5", "admin");
        assertThat(carsBg.form(car.id()).match()).isEqualTo(ModelMatch.Status.SUGGESTED);

        CarsBgListing l = carsBg.recordListing(car.id(), null,
                "https://www.cars.bg/offer/68F0C1E2A4B5C6D7E8F90123?myoffer=1", "admin");
        assertThat(l.offerId()).isEqualTo("68f0c1e2a4b5c6d7e8f90123");
        assertThat(l.url()).isEqualTo("https://www.cars.bg/offer/68f0c1e2a4b5c6d7e8f90123");
        assertThat(carsBg.form(car.id()).listing()).isNotNull();
        assertThat(postedChannels.of(car.id())).extracting(com.premiumcars.social.PostedChannels.Post::network)
                .containsExactly("CARS_BG");
        assertThatThrownBy(() -> carsBg.recordListing(car.id(), null, "https://evil.example/offer/1", "admin"))
                .isInstanceOf(BadRequestException.class);
        carsBg.forgetListing(car.id(), "admin");
        assertThat(carsBg.form(car.id()).listing()).isNull();
        carService.delete(car.id());
    }

    @Test
    void postTemplatesAreSavedPerNetworkAndReset() {
        templates.save(TemplateKey.VIBER, "🎯{{title}}\n🔹Година: {{year}}");
        templates.save(TemplateKey.VIBER, "🎯{{title}}");
        templates.save(TemplateKey.FACEBOOK, "{{title}} {{price}}");
        templates.save(TemplateKey.MOBILE_BG, "{{model}}, {{year}}");

        assertThat(templates.findAll()).extracting(PostTemplate::network, PostTemplate::body)
                .contains(tuple(TemplateKey.VIBER, "🎯{{title}}"), tuple(TemplateKey.FACEBOOK, "{{title}} {{price}}"),
                        tuple(TemplateKey.MOBILE_BG, "{{model}}, {{year}}"));

        templates.delete(TemplateKey.VIBER);
        templates.delete(TemplateKey.FACEBOOK);
        templates.delete(TemplateKey.MOBILE_BG);
        assertThat(templates.findAll()).extracting(PostTemplate::network)
                .doesNotContain(TemplateKey.VIBER, TemplateKey.FACEBOOK, TemplateKey.MOBILE_BG);
    }

    @Test
    void testSiteLogo_SaveFindReplaceDelete_RowFollowsAndSettingsLeaveIt() {
        PostSettings before = postSettings.find();
        try {
            siteLogo.delete();
            assertThat(siteLogo.findPath()).isEmpty();

            siteLogo.savePath("site/a.png");
            assertThat(siteLogo.findPath()).contains("site/a.png");

            postSettings.save(new PostSettings("0888123456", null, null, null));
            assertThat(siteLogo.findPath()).contains("site/a.png");
            postSettings.save(new PostSettings(null, null, null, null));
            assertThat(siteLogo.findPath()).contains("site/a.png");

            siteLogo.savePath("site/b.webp");
            assertThat(siteLogo.findPath()).contains("site/b.webp");

            siteLogo.delete();
            assertThat(siteLogo.findPath()).isEmpty();
        } finally {
            siteLogo.delete();
            postSettings.save(before);
        }
    }

    @Test
    void testSiteLogoStyle_SaveClearAndSettingsSave_ValuesFollowAndSettingsLeaveThem() {
        PostSettings before = postSettings.find();
        LogoStyle styleBefore = siteLogo.findStyle();
        try {
            siteLogoController.setStyle(LogoStyle.NONE);
            assertThat(siteLogoController.get().height()).isNull();

            SiteLogo saved = siteLogoController.setStyle(new LogoStyle(40, 8, 12));
            assertThat(saved).extracting(SiteLogo::height, SiteLogo::radius, SiteLogo::feather)
                    .containsExactly(40, 8, 12);
            assertThat(siteLogoController.publicLogo()).extracting(SiteLogo::height, SiteLogo::radius,
                    SiteLogo::feather).containsExactly(40, 8, 12);

            postSettings.save(new PostSettings("0888123456", null, null, null));
            assertThat(siteLogo.findStyle()).isEqualTo(new LogoStyle(40, 8, 12));

            siteLogoController.setStyle(new LogoStyle(null, 0, null));
            assertThat(siteLogo.findStyle()).isEqualTo(new LogoStyle(null, 0, null));

            SiteLogo cleared = siteLogoController.setStyle(LogoStyle.NONE);
            assertThat(cleared).extracting(SiteLogo::height, SiteLogo::radius, SiteLogo::feather)
                    .containsExactly(null, null, null);
        } finally {
            siteLogo.saveStyle(styleBefore);
            postSettings.save(before);
        }
    }

    @Test
    void testSitemapCars_PublicAndDraftCars_OnlyPublicListedWithSlugAndTime() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        var ids = new java.util.ArrayList<Long>();
        try {
            AdminCar published = sitemapCar(tag, "A", ids);
            AdminCar reserved = sitemapCar(tag, "B", ids);
            AdminCar draft = sitemapCar(tag, "C", ids);
            carService.attachImages(published.id(), List.of(new NewCarImage(null, "https://cdn.example.com/" + tag + ".jpg")));
            carService.changeStatus(published.id(), CarStatus.PUBLISHED);
            carService.changeStatus(reserved.id(), CarStatus.RESERVED);

            var page = sitemapService.cars(0, SitemapService.MAX_SIZE);
            assertThat(page.total()).isGreaterThanOrEqualTo(2);
            var mine = page.items().stream()
                    .filter(i -> i.slug().equals(published.slug()) || i.slug().equals(reserved.slug())
                            || i.slug().equals(draft.slug()))
                    .toList();
            assertThat(mine).extracting(i -> i.slug()).containsExactlyInAnyOrder(published.slug(), reserved.slug());
            assertThat(mine).allSatisfy(i -> assertThat(i.updatedAt()).isNotNull());
            assertThat(mine.stream().filter(i -> i.slug().equals(published.slug())).findFirst().orElseThrow().imageUrl())
                    .isEqualTo("https://cdn.example.com/" + tag + ".jpg");
            assertThat(mine.stream().filter(i -> i.slug().equals(reserved.slug())).findFirst().orElseThrow().imageUrl())
                    .isNull();

            assertThat(sitemapService.cars(0, 1).items()).hasSize(1);
            assertThatThrownBy(() -> sitemapService.cars(0, 0)).isInstanceOf(BadRequestException.class);
            assertThatThrownBy(() -> sitemapService.cars(-1, 10)).isInstanceOf(BadRequestException.class);
        } finally {
            ids.forEach(carService::delete);
        }
    }

    private AdminCar sitemapCar(String tag, String suffix, java.util.List<Long> ids) {
        CarSpecs specs = CarSpecs.builder().title("Sitemap Test " + tag + suffix).make("Sitemapmake").model("T")
                .year(2022).build();
        var imported = new ImportedCar("sm-" + tag + suffix, null, specs, new BigDecimal("10000"), "USD",
                List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.AUTOHOME,
                "https://global.autohome.com.cn/en/test/sitemap-" + tag + suffix);
        ids.add(car.id());
        return car;
    }

    @Test
    void testSiteShareImage_SaveFindReplaceDelete_RowIsSeparateFromLogoAndSettings() {
        PostSettings before = postSettings.find();
        String logoBefore = siteLogo.findPath().orElse(null);
        try {
            siteShareImage.delete();
            siteLogo.savePath("site/logo.png");
            assertThat(siteShareImage.findPath()).isEmpty();

            siteShareImage.savePath("site/share-a.png");
            assertThat(siteShareImage.findPath()).contains("site/share-a.png");
            assertThat(siteLogo.findPath()).contains("site/logo.png");

            postSettings.save(new PostSettings(null, null, null, null));
            assertThat(siteShareImage.findPath()).contains("site/share-a.png");

            siteShareImage.savePath("site/share-b.webp");
            assertThat(siteShareImage.findPath()).contains("site/share-b.webp");

            siteShareImage.delete();
            assertThat(siteShareImage.findPath()).isEmpty();
            assertThat(siteLogo.findPath()).contains("site/logo.png");
        } finally {
            siteShareImage.delete();
            if (logoBefore == null) {
                siteLogo.delete();
            } else {
                siteLogo.savePath(logoBefore);
            }
            postSettings.save(before);
        }
    }

    @Test
    void postSettingsAreSavedAndBlankMeansDefault() {
        assertThat(postSettings.save(new PostSettings(" 0888123456 ", "https://invite.viber.com/x", "Пловдив",
                " 1234567890 "))).isEqualTo(new PostSettings("0888123456", "https://invite.viber.com/x", "Пловдив",
                "1234567890"));

        PostSettings back = postSettings.save(new PostSettings("0888123456", "  ", null, ""));
        assertThat(back).isEqualTo(new PostSettings("0888123456", null, null, null));
        assertThat(postSettings.find()).isEqualTo(back);

        assertThat(publicContact.contact()).isEqualTo(back); // the public site shows the same details

        postSettings.save(new PostSettings(null, null, null, null));
        assertThat(postSettings.find()).isEqualTo(new PostSettings(null, null, null, null));
    }

    @Test
    void testPostSettings_GoogleFields_SavedReadBackAndBlankRemoves() {
        PostSettings before = postSettings.find();
        try {
            var full = new PostSettings("0888123456", null, null, null, " AW-1234567890 ", "G-ABCDEF1234",
                    "lead_Label-1", " phoneLabel2 ", "viber-label3");
            PostSettings saved = postSettings.save(full);
            assertThat(saved.googleAdsId()).isEqualTo("AW-1234567890");
            assertThat(saved.googleAnalyticsId()).isEqualTo("G-ABCDEF1234");
            assertThat(saved.googleLeadLabel()).isEqualTo("lead_Label-1");
            assertThat(saved.googlePhoneLabel()).isEqualTo("phoneLabel2");
            assertThat(saved.googleViberLabel()).isEqualTo("viber-label3");
            assertThat(postSettings.find()).isEqualTo(saved);
            assertThat(publicContact.contact()).isEqualTo(saved);

            PostSettings partial = postSettings.save(new PostSettings(null, null, null, null, "AW-1234567890", "  ",
                    null, "", "viber-label3"));
            assertThat(partial.googleAnalyticsId()).isNull();
            assertThat(partial.googleLeadLabel()).isNull();
            assertThat(partial.googlePhoneLabel()).isNull();
            assertThat(partial.googleAdsId()).isEqualTo("AW-1234567890");
            assertThat(postSettings.find()).isEqualTo(partial);

            postSettings.save(new PostSettings(null, null, null, null));
            assertThat(postSettings.find()).isEqualTo(new PostSettings(null, null, null, null));
        } finally {
            postSettings.save(before);
        }
    }

    @Test
    void testPostSettings_LocationFields_SavedReadBackAndBlankRemoves() {
        PostSettings before = postSettings.find();
        try {
            var full = new PostSettings("0888123456", null, null, null, null, null, null, null, null,
                    " Korea line ", "China line", " ");
            PostSettings saved = postSettings.save(full);
            assertThat(saved.locationKr()).isEqualTo("Korea line");
            assertThat(saved.locationCn()).isEqualTo("China line");
            assertThat(saved.locationCa()).isNull();
            assertThat(saved.phone()).isEqualTo("0888123456");
            assertThat(postSettings.find()).isEqualTo(saved);
            assertThat(publicContact.contact()).isEqualTo(saved);

            PostSettings changed = postSettings.save(new PostSettings(null, null, null, null, null, null, null, null,
                    null, null, null, "Canada line"));
            assertThat(changed.locationKr()).isNull();
            assertThat(changed.locationCn()).isNull();
            assertThat(changed.locationCa()).isEqualTo("Canada line");
        } finally {
            postSettings.save(before);
        }
    }

    @Test
    void testPricingProfiles_AutotraderCa_SeededWithoutTable() {
        PricingProfile ca = carService.pricingProfiles().stream()
                .filter(p -> p.id() == PriceProfile.AUTOTRADER_CA).findFirst().orElseThrow();
        assertThat(ca.dutyBrackets()).isEmpty();
        assertThat(ca.seaFreight()).isPositive();
    }

    @Test
    void inquiriesKeepWhereTheyCameFromAndTheReportCountsThem() {
        String campaign = "test-" + UUID.randomUUID();
        var withLink = new Attribution(" facebook ", "social", campaign, "reel-1", "/cars/x?utm_source=facebook",
                "l.facebook.com");
        inquiryService.create(new InquiryRequest("A", "0888000001", null, null, null, null, true, withLink));
        inquiryService.create(new InquiryRequest("B", "0888000002", null, null, null, null, true, withLink));
        inquiryService.create(new InquiryRequest("C", "0888000003", null, null, null, null, true, 
                new Attribution("", " ", null, null, "x".repeat(400), null)));

        // the short form: no name
        var nameless = inquiryService.create(new InquiryRequest(null, "0888000004", null,
                "Търся: Kia Sportage, от 2021 г.", null, null, true, null));
        assertThat(inquiryService.list(Inquiry.Status.NEW, 0, 1).items().getFirst())
                .satisfies(i -> assertThat(i.id()).isEqualTo(nameless.id()))
                .satisfies(i -> assertThat(i.name()).isEmpty());

        var newest = inquiryService.list(Inquiry.Status.NEW, 0, 4).items().subList(1, 4);
        assertThat(newest.get(0).attribution().utmSource()).isNull();
        assertThat(newest.get(0).attribution().landingPath()).hasSize(300);
        assertThat(newest.get(1).attribution()).isEqualTo(new Attribution("facebook", "social", campaign, "reel-1",
                "/cars/x?utm_source=facebook", "l.facebook.com"));

        var report = inquiryService.report(null, null);
        assertThat(report.to()).isEqualTo(report.from().plusDays(29));
        assertThat(report.total()).isGreaterThanOrEqualTo(3);
        assertThat(report.byUtmCampaign()).anySatisfy(c -> {
            assertThat(c.key()).isEqualTo(campaign);
            assertThat(c.count()).isEqualTo(2);
        });
        assertThat(report.byUtmSource()).extracting(c -> c.key()).contains("facebook");
        assertThat(report.byWeek()).isNotEmpty();
        assertThat(report.byWeek().stream().mapToLong(w -> w.count()).sum()).isEqualTo(report.total());
        assertThat(report.byCar()).anySatisfy(c -> assertThat(c.carId()).isNull());

        assertThat(inquiryService.report(report.to().plusDays(1), report.to().plusDays(7)).total()).isZero();
        assertThatThrownBy(() -> inquiryService.report(report.to(), report.from()))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> inquiryService.report(report.to().minusYears(2), report.to()))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void deliveredCarsArePublishedOnlyWithConsent() {
        String ref = "IC" + UUID.randomUUID().toString().substring(0, 8);
        AdminCar car = carService.createDraft(new ImportedCar(ref, null,
                CarSpecs.builder().title("Kia K5 2022").make("Kia").model("K5").build(), new BigDecimal("15000"),
                "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/goods/detail?listingId=" + ref);

        assertThatThrownBy(() -> deliveredCars.create(new DeliveredCarRequest(null, " ", "Георги", null, null, null,
                true, true))).isInstanceOf(BadRequestException.class); // no car
        assertThatThrownBy(() -> deliveredCars.create(new DeliveredCarRequest(null, "Kia K5", "Георги", null, null,
                null, false, true))).isInstanceOf(BadRequestException.class); // no consent

        var hidden = deliveredCars.create(new DeliveredCarRequest(car.id(), "", " Георги ", "Пловдив",
                " Доволен съм! ", LocalDate.of(2026, 10, 1), true, false));
        assertThat(hidden.carTitle()).isEqualTo(car.specs().title()); // taken from the car
        assertThat(hidden.customerName()).isEqualTo("Георги");
        assertThat(hidden.quote()).isEqualTo("Доволен съм!");
        assertThat(deliveredCars.listPublic(50)).noneMatch(d -> d.id() == hidden.id());

        var shown = deliveredCars.update(hidden.id(), new DeliveredCarRequest(car.id(), "Kia K5 2022", "Георги",
                "Пловдив", "Доволен съм!", LocalDate.of(2026, 10, 1), true, true));
        assertThat(shown.carTitle()).isEqualTo("Kia K5 2022");
        assertThat(deliveredCars.listPublic(50)).anySatisfy(d -> {
            assertThat(d.id()).isEqualTo(hidden.id());
            assertThat(d.carSlug()).isNull(); // the car is a draft: no link
            assertThat(d.photoUrl()).isNull();
        });

        byte[] jpeg = new byte[2048];
        jpeg[0] = (byte) 0xff;
        jpeg[1] = (byte) 0xd8;
        jpeg[2] = (byte) 0xff;
        jpeg[2046] = (byte) 0xff;
        jpeg[2047] = (byte) 0xd9;
        assertThat(deliveredCars.setPhoto(hidden.id(), jpeg).photoUrl()).endsWith(".jpg");
        assertThatThrownBy(() -> deliveredCars.setPhoto(hidden.id(), new byte[2048]))
                .isInstanceOf(BadRequestException.class);
        assertThat(deliveredCars.deletePhoto(hidden.id()).photoUrl()).isNull();

        carService.changeStatus(car.id(), CarStatus.PUBLISHED);
        assertThat(deliveredCars.listPublic(50)).filteredOn(d -> d.id() == hidden.id())
                .extracting(d -> d.carSlug()).containsExactly(car.slug());

        carService.delete(car.id()); // the story stays, without the link
        assertThat(deliveredCars.get(hidden.id()).carId()).isNull();
        deliveredCars.delete(hidden.id());
        assertThat(deliveredCars.listAdmin()).noneMatch(d -> d.id() == hidden.id());
    }

    @Test
    void guaziCarsUseTheAutohomeFormulaAndCountAsChina() {
        String ref = "gz" + UUID.randomUUID().toString().substring(0, 8);
        var imported = new ImportedCar(ref, "Shenyang, China", CarSpecs.builder().title("BYD Song MAX 2021")
                .make("BYD").build(), new BigDecimal("7603"), "USD", List.of(), List.of());
        AdminCar car = carService.createDraft(imported, CarSource.GUAZI,
                "https://en.guazi.com/products/byd-song-max-2021-" + ref + ".html");
        assertThat(car.pricing().profile()).isEqualTo(PriceProfile.AUTOHOME);
        assertThat(car.price()).isNotNull();

        carService.changeStatus(car.id(), CarStatus.PUBLISHED);
        var china = new CarFilter(null, null, null, null, null, Origin.CN, null, null, null, null, null);
        assertThat(carService.searchPublic(china, null, 0, 48).items())
                .anySatisfy(c -> {
                    assertThat(c.id()).isEqualTo(car.id());
                    assertThat(c.origin()).isEqualTo(Origin.CN);
                });
        carService.delete(car.id());
    }

    private static PricingProfile withSeaAndMarkup(PricingProfile p, String sea, String markupLow) {
        return new PricingProfile(null, new BigDecimal(sea), p.landTransport(), p.commission(), p.dutyVatPct(),
                p.dutyBrackets(), new BigDecimal(markupLow), p.markupHigh(), p.markupThreshold(), p.extraSeaFreight(),
                p.extraSeaModels(), null);
    }

    @Test
    void testUpdatePricingProfile_ExtraSeaModels_ChosenCarsPayIt() {
        PricingProfile original = carService.pricingProfiles().stream()
                .filter(p -> p.id() == PriceProfile.AUTOWINI).findFirst().orElseThrow();
        var santaFe = carService.createDraft(new ImportedCar("IXS1", null, CarSpecs.builder().title("Hyundai Santa Fe")
                .make("Hyundai").model("Santa Fe").build(), new BigDecimal("15700"), "EUR", List.of(), List.of()),
                CarSource.AUTOWINI, "https://www.autowini.com/test/" + UUID.randomUUID());
        try {
            PricingProfile chosen = new PricingProfile(null, original.seaFreight(), original.landTransport(),
                    original.commission(), original.dutyVatPct(), original.dutyBrackets(), original.markupLow(),
                    original.markupHigh(), original.markupThreshold(), new BigDecimal("800"),
                    List.of(new ExtraSeaModel("HY", "Hyundai", "Santa-Fe"), new ExtraSeaModel(null, "HYUNDAI", "santa-fe"),
                            new ExtraSeaModel(null, "Kia", null)), null);
            PricingProfile saved = carService.updatePricingProfile(PriceProfile.AUTOWINI, chosen);
            assertThat(saved.extraSeaFreight()).isEqualByComparingTo("800");
            assertThat(saved.extraSeaModels()).containsExactly(new ExtraSeaModel("HY", "Hyundai", "Santa-Fe"),
                    new ExtraSeaModel(null, "Kia", null));

            var before = carService.getAdmin(santaFe.id()).price().totalEur();
            var after = carService.recalculatePrice(santaFe.id()).price();
            assertThat(after.extraSeaFreightEur()).isEqualByComparingTo("800");
            assertThat(after.totalEur()).isEqualByComparingTo(before.add(new BigDecimal("800")));

            var current = carService.getAdmin(santaFe.id());
            var tucson = carService.update(santaFe.id(), new CarUpdateRequest(
                    current.specs().toBuilder().model("Tucson").build(), current.pricing()));
            assertThat(tucson.price().totalEur()).isEqualByComparingTo(before);
            assertThat(tucson.price().extraSeaFreightEur()).isNull();
        } finally {
            carService.updatePricingProfile(PriceProfile.AUTOWINI, original);
            carService.delete(santaFe.id());
        }
    }

    @Test
    void recalculationsRepriceByHandAndReportWhereTheChangedCarsArePosted() throws InterruptedException {
        var posted = carService.createDraft(new ImportedCar("ICR1", null, CarSpecs.builder().title("Kia K5 R1").build(),
                new BigDecimal("25000"), "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/test/" + UUID.randomUUID());
        var handPriced = carService.createDraft(new ImportedCar("ICR2", null, CarSpecs.builder().title("Kia K5 R2")
                .build(), new BigDecimal("20000"), "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/test/" + UUID.randomUUID());
        carService.update(handPriced.id(), new CarUpdateRequest(handPriced.specs(),
                new PricingInputs(new BigDecimal("20000"), "EUR", PriceProfile.AUTOWINI, null, new BigDecimal("27000"))));
        mobileBg.saveListing(posted.id(), "1234", "https://www.mobile.bg/obiava-1234", java.time.Instant.now(), "admin");
        assertThat(posted.price().totalEur()).isEqualByComparingTo("32700");

        PricingProfile original = carService.pricingProfiles().stream()
                .filter(p -> p.id() == PriceProfile.AUTOWINI).findFirst().orElseThrow();
        try {
            carService.updatePricingProfile(PriceProfile.AUTOWINI, withSeaAndMarkup(original, "1200", "1200"));
            assertThat(carService.getAdmin(posted.id()).price().totalEur()).isEqualByComparingTo("32700"); // by hand only

            var run = priceRecalc.start(CarSource.AUTOWINI, PriceRecalcService.Mode.STORED, "admin");
            for (int i = 0; i < 300 && priceRecalc.recent().getFirst().status().equals("RUNNING"); i++) {
                Thread.sleep(100);
            }
            var done = priceRecalc.recent().getFirst();
            assertThat(done.id()).isEqualTo(run.id());
            assertThat(done.status()).isEqualTo("DONE");
            assertThat(done.scope()).isEqualTo("AUTOWINI");
            assertThat(done.processed()).isEqualTo(done.total());
            assertThat(done.fixedPrice()).isGreaterThanOrEqualTo(1);

            assertThat(carService.getAdmin(posted.id()).price().totalEur()).isEqualByComparingTo("32900");
            assertThat(carService.getAdmin(handPriced.id()).price().totalEur()).isEqualByComparingTo("27000");
            var report = priceRecalc.items(run.id(), "CHANGED", true, 0, 50);
            assertThat(report.items()).filteredOn(i -> Long.valueOf(posted.id()).equals(i.carId())).singleElement()
                    .satisfies(i -> assertThat(i.oldPriceEur()).isEqualByComparingTo("32700"))
                    .satisfies(i -> assertThat(i.newPriceEur()).isEqualByComparingTo("32900"))
                    .satisfies(i -> assertThat(i.posted()).extracting(p -> p.network()).containsExactly("MOBILE_BG"));
            assertThat(priceRecalc.items(run.id(), null, false, 0, 50).items())
                    .noneMatch(i -> Long.valueOf(handPriced.id()).equals(i.carId())); // its final price did not change
            assertThat(priceRecalc.items(run.id(), "CHANGED", false, posted.id(), 0, 50).items())
                    .extracting(i -> i.carId()).containsExactly(posted.id());
            assertThat(priceRecalc.items(run.id(), "CHANGED", false, handPriced.id(), 0, 50).totalItems()).isZero();
            assertThat(priceRecalc.items(run.id(), "FIXED", false, handPriced.id(), 0, 50).items())
                    .extracting(i -> i.carId()).containsExactly(handPriced.id());
        } finally {
            carService.updatePricingProfile(PriceProfile.AUTOWINI, original);
            carService.delete(posted.id());
            carService.delete(handPriced.id());
        }
    }

    private AdminCar recalcCar(String title) {
        AdminCar car = carService.createDraft(new ImportedCar("IC" + UUID.randomUUID(), null,
                CarSpecs.builder().title(title).build(), new BigDecimal("25000"), "EUR", List.of(), List.of()),
                CarSource.AUTOWINI, "https://www.autowini.com/test/" + UUID.randomUUID());
        carRepository.savePrice(car.id(), BigDecimal.ONE, null);
        return car;
    }

    private PriceRecalcRepository.Run awaitRecalc(long runId) throws InterruptedException {
        for (int i = 0; i < 300 && priceRecalcRuns.find(runId).orElseThrow().status().equals("RUNNING"); i++) {
            Thread.sleep(100);
        }
        return priceRecalcRuns.find(runId).orElseThrow();
    }

    @Test
    void testResumeRunning_RunStoppedAfterFirstCar_ContinuesWithNextAndCountsWholeRun() throws InterruptedException {
        AdminCar first = recalcCar("Kia K5 Resume 1");
        AdminCar second = recalcCar("Kia K5 Resume 2");
        AdminCar third = recalcCar("Kia K5 Resume 3");
        long runId = priceRecalcRuns.start("AUTOWINI", "STORED", "admin", 3, third.id());
        try {
            priceRecalcRuns.progress(runId, 1, 1, 0, 0, first.id());

            priceRecalc.resumeRunning();
            var done = awaitRecalc(runId);

            assertThat(done.status()).isEqualTo("DONE");
            assertThat(done.total()).isEqualTo(3);
            assertThat(done.processed()).isEqualTo(3);
            assertThat(done.changed()).isEqualTo(3);
            assertThat(priceRecalcRuns.position(runId)).hasValue(
                    new PriceRecalcRepository.Position(third.id(), third.id()));
            assertThat(carRepository.findById(first.id()).orElseThrow().totalPriceEur()).isEqualByComparingTo("1");
            assertThat(carRepository.findById(second.id()).orElseThrow().totalPriceEur()).isGreaterThan(new BigDecimal("25000"));
            assertThat(carRepository.findById(third.id()).orElseThrow().totalPriceEur()).isGreaterThan(new BigDecimal("25000"));
            assertThat(priceRecalc.items(runId, "CHANGED", false, 0, 50).items()).extracting(i -> i.carId())
                    .containsExactlyInAnyOrder(second.id(), third.id());
        } finally {
            jdbcClient.sql("DELETE FROM price_recalc_run WHERE id = :id").param("id", runId).update();
            carService.delete(first.id());
            carService.delete(second.id());
            carService.delete(third.id());
        }
    }

    @Test
    void testResumeRunning_EndPastTheCarsAtStart_StopsAtThoseCars() throws InterruptedException {
        AdminCar before = recalcCar("Kia K5 Cap Before");
        AdminCar after = recalcCar("Kia K5 Cap After");
        jdbcClient.sql("UPDATE car SET created_at = now() + interval '1 hour' WHERE id = :id")
                .param("id", after.id()).update();
        long runId = priceRecalcRuns.start("AUTOWINI", "STORED", "admin", 1, after.id());
        try {
            priceRecalcRuns.progress(runId, 0, 0, 0, 0, before.id() - 1);

            priceRecalc.resumeRunning();
            var done = awaitRecalc(runId);

            assertThat(done.status()).isEqualTo("DONE");
            assertThat(priceRecalcRuns.position(runId).orElseThrow().endCarId()).isLessThan(after.id());
            assertThat(carRepository.findById(before.id()).orElseThrow().totalPriceEur())
                    .isGreaterThan(new BigDecimal("25000"));
            assertThat(carRepository.findById(after.id()).orElseThrow().totalPriceEur()).isEqualByComparingTo("1");
        } finally {
            jdbcClient.sql("DELETE FROM price_recalc_run WHERE id = :id").param("id", runId).update();
            carService.delete(before.id());
            carService.delete(after.id());
        }
    }

    @Test
    void testResumeRunning_OldRunWithNotedCar_ContinuesAfterThatCar() throws InterruptedException {
        AdminCar first = recalcCar("Kia K5 Old Resume 1");
        AdminCar second = recalcCar("Kia K5 Old Resume 2");
        long runId = jdbcClient.sql("""
                INSERT INTO price_recalc_run (scope, mode, status, started_by, total, processed, changed)
                VALUES ('AUTOWINI', 'STORED', 'RUNNING', 'admin', 2, 1, 1) RETURNING id""")
                .query(Long.class).single();
        jdbcClient.sql("INSERT INTO price_recalc_item (run_id, car_id, kind, title) VALUES (:run, :car, 'CHANGED', 'x')")
                .param("run", runId).param("car", first.id()).update();
        try {
            priceRecalc.resumeRunning();
            var done = awaitRecalc(runId);

            assertThat(done.status()).isEqualTo("DONE");
            assertThat(priceRecalcRuns.position(runId).orElseThrow().lastCarId()).isGreaterThanOrEqualTo(second.id());
            assertThat(carRepository.findById(first.id()).orElseThrow().totalPriceEur()).isEqualByComparingTo("1");
            assertThat(carRepository.findById(second.id()).orElseThrow().totalPriceEur())
                    .isGreaterThan(new BigDecimal("25000"));
        } finally {
            jdbcClient.sql("DELETE FROM price_recalc_run WHERE id = :id").param("id", runId).update();
            carService.delete(first.id());
            carService.delete(second.id());
        }
    }

    @Test
    void testItems_FixedKind_ListsTheScopesHandPricedCars() {
        AdminCar fixed = recalcCar("Kia K5 Hand Priced");
        AdminCar plain = recalcCar("Kia K5 Formula Priced");
        jdbcClient.sql("UPDATE car SET fixed_total_eur = 12345 WHERE id = :id").param("id", fixed.id()).update();
        long runId = priceRecalcRuns.start("AUTOWINI", "STORED", "admin", 2, plain.id());
        try {
            var page = priceRecalc.items(runId, "fixed", false, 0, 200);

            assertThat(page.items()).extracting(i -> i.carId()).contains(fixed.id()).doesNotContain(plain.id());
            var item = page.items().stream().filter(i -> i.carId().equals(fixed.id())).findFirst().orElseThrow();
            assertThat(item.kind()).isEqualTo("FIXED");
            assertThat(item.newPriceEur()).isEqualByComparingTo("12345");
            assertThat(item.oldPriceEur()).isGreaterThan(new BigDecimal("25000"));
            assertThatThrownBy(() -> priceRecalc.items(runId, "other", false, 0, 20))
                    .isInstanceOf(BadRequestException.class);
        } finally {
            jdbcClient.sql("DELETE FROM price_recalc_run WHERE id = :id").param("id", runId).update();
            carService.delete(fixed.id());
            carService.delete(plain.id());
        }
    }

    @Test
    void testResumeRunning_RunWithoutPosition_Abandoned() throws InterruptedException {
        AdminCar car = recalcCar("Kia K5 Old Run");
        long runId = jdbcClient.sql("""
                INSERT INTO price_recalc_run (scope, mode, status, started_by, total, processed)
                VALUES ('AUTOWINI', 'STORED', 'RUNNING', 'admin', 10, 4) RETURNING id""")
                .query(Long.class).single();
        try {
            priceRecalc.resumeRunning();
            var run = awaitRecalc(runId);

            assertThat(run.status()).isEqualTo("FAILED");
            assertThat(run.processed()).isEqualTo(4);
            assertThat(run.message()).startsWith("Interrupted");
            assertThat(run.finishedAt()).isNotNull();
            assertThat(carRepository.findById(car.id()).orElseThrow().totalPriceEur()).isEqualByComparingTo("1");
        } finally {
            jdbcClient.sql("DELETE FROM price_recalc_run WHERE id = :id").param("id", runId).update();
            carService.delete(car.id());
        }
    }

    @Test
    void testStart_WhileResumedRunGoesOn_Refused() throws InterruptedException {
        AdminCar car = recalcCar("Kia K5 Busy");
        long runId = priceRecalcRuns.start("AUTOWINI", "STORED", "admin", 1, car.id());
        try {
            priceRecalcRuns.progress(runId, 0, 0, 0, 0, car.id() - 1);
            assertThatThrownBy(() -> priceRecalc.start(CarSource.AUTOWINI, PriceRecalcService.Mode.STORED, "admin"))
                    .isInstanceOf(BadRequestException.class);
            assertThatThrownBy(() -> priceRecalc.delete(runId)).isInstanceOf(BadRequestException.class);

            priceRecalc.resumeRunning();

            assertThat(awaitRecalc(runId).status()).isEqualTo("DONE");
            assertThat(carRepository.findById(car.id()).orElseThrow().totalPriceEur()).isGreaterThan(new BigDecimal("25000"));
        } finally {
            jdbcClient.sql("DELETE FROM price_recalc_run WHERE id = :id").param("id", runId).update();
            carService.delete(car.id());
        }
    }

    @Test
    void testAddRemoved_WithFacts_ReadsThemBack() {
        long runId = autoImportRuns.start(CarSource.GUAZI, false);
        try {
            var firstSeen = java.time.Instant.parse("2026-10-01T08:30:00Z");
            autoImportRuns.addRemoved(runId, CarSource.GUAZI, null, "BYD Seal 06 DM-i 2024", "byd-seal-06-dm-i-2024-9",
                    "https://en.guazi.com/car-detail/removed-facts.html", false, List.of(),
                    new com.premiumcars.autoimport.AutoImportRunRepository.RemovedFacts("BYD", "Seal 06 DM-i", 2024,
                            "PLUGIN_HYBRID", 12_000, new BigDecimal("14250.50"), new BigDecimal("21990.00"),
                            firstSeen));

            var removed = autoImportRuns.removed(runId);
            assertThat(removed).singleElement().satisfies(r -> assertThat(r.title()).isEqualTo("BYD Seal 06 DM-i 2024"));
            assertThat(autoImportRuns.facts(removed.getFirst().id())).hasValueSatisfying(f -> {
                assertThat(f.make()).isEqualTo("BYD");
                assertThat(f.model()).isEqualTo("Seal 06 DM-i");
                assertThat(f.year()).isEqualTo(2024);
                assertThat(f.fuelType()).isEqualTo("PLUGIN_HYBRID");
                assertThat(f.mileageKm()).isEqualTo(12_000);
                assertThat(f.fobPriceEur()).isEqualByComparingTo("14250.50");
                assertThat(f.priceEur()).isEqualByComparingTo("21990.00");
                assertThat(f.firstSeen()).isEqualTo(firstSeen);
            });
        } finally {
            jdbcClient.sql("DELETE FROM auto_import_run WHERE id = :id").param("id", runId).update();
        }
    }

    @Test
    void testNameRemoved_RowWithoutMake_NamesItOnce() {
        long runId = autoImportRuns.start(CarSource.AUTOWINI, false);
        try {
            autoImportRuns.addRemoved(runId, CarSource.AUTOWINI, null, "Hyundai Grandeur IG 2.4 Modern",
                    "hyundai-grandeur-2019-10", "https://www.autowini.com/removed-facts", true, List.of());
            long id = autoImportRuns.removed(runId).getFirst().id();

            assertThat(autoImportRuns.facts(id)).hasValueSatisfying(f -> assertThat(f.make()).isNull());
            assertThat(autoImportRuns.unnamedRemoved(id - 1, 10)).extracting(r -> r.id()).contains(id);

            assertThat(autoImportRuns.nameRemoved(id, "Hyundai", "Grandeur", 2019)).isTrue();
            assertThat(autoImportRuns.nameRemoved(id, "Kia", "K5", 2020)).isFalse();

            assertThat(autoImportRuns.facts(id)).hasValueSatisfying(f -> {
                assertThat(f.make()).isEqualTo("Hyundai");
                assertThat(f.model()).isEqualTo("Grandeur");
                assertThat(f.year()).isEqualTo(2019);
            });
            assertThat(autoImportRuns.unnamedRemoved(id - 1, 10)).extracting(r -> r.id()).doesNotContain(id);
        } finally {
            jdbcClient.sql("DELETE FROM auto_import_run WHERE id = :id").param("id", runId).update();
        }
    }

    private void removedRow(long runId, String make, String model, Integer year, String price,
                            java.time.Instant firstSeen) {
        autoImportRuns.addRemoved(runId, CarSource.AUTOWINI, null, "Removed report row", "removed-report-row",
                "https://www.autowini.com/removed-report", false, List.of(),
                new com.premiumcars.autoimport.AutoImportRunRepository.RemovedFacts(make, model, year, "GASOLINE",
                        50_000, null, price == null ? null : new BigDecimal(price), firstSeen));
    }

    @Test
    void testReport_RemovedRows_GroupsFiltersAndAverages() {
        String make = "Testmake Q7Z";
        long runId = autoImportRuns.start(CarSource.AUTOWINI, false);
        jdbcClient.sql("""
                INSERT INTO auto_import_brand (source, code, name, year_from)
                VALUES ('AUTOWINI', 'TQ7Z', :name, 2018)""").param("name", make).update();
        try {
            var now = java.time.Instant.now();
            removedRow(runId, make, "M1", 2022, "10000", now.minus(10, java.time.temporal.ChronoUnit.DAYS));
            removedRow(runId, make, "M1", 2022, "20000", now.minus(20, java.time.temporal.ChronoUnit.DAYS));
            removedRow(runId, make, "M2", 2023, "30000", null);
            removedRow(runId, make, "M1", 2022, "40000", now.minus(300, java.time.temporal.ChronoUnit.DAYS));
            removedRow(runId, "Nobrand Q7Z", "X", 2020, "5000", null);
            removedRow(runId, null, null, null, null, null);
            jdbcClient.sql("""
                    UPDATE auto_import_removed SET removed_at = now() - interval '200 days'
                    WHERE run_id = :run AND price_eur = 40000""").param("run", runId).update();

            var src = CarSource.AUTOWINI;
            var byMake = removedReport.report(30, src, com.premiumcars.autoimport.RemovedGroupBy.MAKE,
                    "testmake q7z", null, null);
            assertThat(byMake.total()).isEqualTo(3);
            assertThat(byMake.rows()).singleElement().satisfies(r -> {
                assertThat(r.make()).isEqualTo(make);
                assertThat(r.model()).isNull();
                assertThat(r.year()).isNull();
                assertThat(r.count()).isEqualTo(3);
                assertThat(r.sharePct()).isEqualTo(100.0);
                assertThat(r.avgPriceEur()).isEqualTo(20_000L);
                assertThat(r.avgDaysListed()).isBetween(14.9, 15.1);
            });
            assertThat(byMake.unrecognized()).isGreaterThanOrEqualTo(1);
            assertThat(byMake.makes()).contains(make).doesNotContain("Nobrand Q7Z");
            assertThat(byMake.models()).containsExactly("M1", "M2");
            assertThat(byMake.weeks()).singleElement().satisfies(w -> assertThat(w.count()).isEqualTo(3));
            assertThat(byMake.firstRemovedAt()).isNotNull();

            var byModel = removedReport.report(30, src, com.premiumcars.autoimport.RemovedGroupBy.MODEL, make, null,
                    null);
            assertThat(byModel.rows()).extracting(r -> r.model(), r -> r.count(), r -> r.sharePct())
                    .containsExactly(tuple("M1", 2, 66.7), tuple("M2", 1, 33.3));

            var byModelYear = removedReport.report(null, src,
                    com.premiumcars.autoimport.RemovedGroupBy.MODEL_YEAR, make, null, null);
            assertThat(byModelYear.total()).isEqualTo(4);
            assertThat(byModelYear.rows()).extracting(r -> r.model(), r -> r.year(), r -> r.count())
                    .containsExactly(tuple("M1", 2022, 3), tuple("M2", 2023, 1));
            assertThat(byModelYear.weeks()).hasSize(2);
            assertThat(byModelYear.weeks().stream().mapToInt(w -> w.count()).sum()).isEqualTo(4);
            assertThat(byModelYear.weeks().getFirst().weekStart()).matches("\\d{4}-\\d{2}-\\d{2}");

            var byYear = removedReport.report(30, src, com.premiumcars.autoimport.RemovedGroupBy.YEAR, make, "M1", null);
            assertThat(byYear.total()).isEqualTo(2);
            assertThat(byYear.rows()).singleElement().satisfies(r -> {
                assertThat(r.make()).isNull();
                assertThat(r.year()).isEqualTo(2022);
            });

            var other = removedReport.report(30, CarSource.GUAZI, com.premiumcars.autoimport.RemovedGroupBy.MAKE,
                    make, null, null);
            assertThat(other.total()).isZero();
            assertThat(other.rows()).isEmpty();
        } finally {
            jdbcClient.sql("DELETE FROM auto_import_run WHERE id = :id").param("id", runId).update();
            jdbcClient.sql("DELETE FROM auto_import_brand WHERE source = 'AUTOWINI' AND code = 'TQ7Z'").update();
        }
    }

    @Test
    void testResetRemovedStats_RowsBeforeAndAfter_CountsOnlyLaterRows() {
        String make = "Testmake R8X";
        java.time.Instant previous = autoImportSettings.removedStatsFrom();
        long runId = autoImportRuns.start(CarSource.AUTOWINI, false);
        jdbcClient.sql("""
                INSERT INTO auto_import_brand (source, code, name, year_from)
                VALUES ('AUTOWINI', 'TR8X', :name, 2018)""").param("name", make).update();
        try {
            removedRow(runId, make, "M1", 2022, "10000", null);
            removedRow(runId, make, "M2", 2022, "20000", null);
            jdbcClient.sql("""
                    UPDATE auto_import_removed SET removed_at = now() - interval '1 hour'
                    WHERE run_id = :run""").param("run", runId).update();

            java.time.Instant from = autoImportSettings.resetRemovedStats();
            assertThat(autoImportSettings.removedStatsFrom()).isEqualTo(from);
            removedRow(runId, make, "M1", 2023, "30000", null);

            var report = removedReport.report(null, CarSource.AUTOWINI, com.premiumcars.autoimport.RemovedGroupBy.MODEL,
                    make, null, autoImportSettings.removedStatsFrom());
            assertThat(report.total()).isEqualTo(1);
            assertThat(report.statsFrom()).isEqualTo(from);
            assertThat(report.rows()).extracting(r -> r.model(), r -> r.count()).containsExactly(tuple("M1", 1));
            assertThat(report.models()).containsExactly("M1");
            assertThat(report.weeks().stream().mapToInt(w -> w.count()).sum()).isEqualTo(1);
            assertThat(report.firstRemovedAt()).isBefore(from);

            var all = removedReport.report(null, CarSource.AUTOWINI, com.premiumcars.autoimport.RemovedGroupBy.MAKE,
                    make, null, null);
            assertThat(all.total()).isEqualTo(3);
            assertThat(all.statsFrom()).isNull();
            assertThat(autoImportRuns.removed(runId)).hasSize(3);
        } finally {
            autoImportSettings.setRemovedStatsFrom(previous);
            jdbcClient.sql("DELETE FROM auto_import_run WHERE id = :id").param("id", runId).update();
            jdbcClient.sql("DELETE FROM auto_import_brand WHERE source = 'AUTOWINI' AND code = 'TR8X'").update();
        }
    }

    @Test
    void testReport_OutOfFiltersRows_LeftOut() {
        String make = "Testmake F3W";
        long runId = autoImportRuns.start(CarSource.AUTOWINI, false);
        jdbcClient.sql("""
                INSERT INTO auto_import_brand (source, code, name, year_from)
                VALUES ('AUTOWINI', 'TF3W', :name, 2018)""").param("name", make).update();
        try {
            removedRow(runId, make, "M1", 2022, "10000", null);
            autoImportRuns.addRemoved(runId, CarSource.AUTOWINI, null, "Out of filters", "out-of-filters",
                    "https://www.autowini.com/out-of-filters", false, List.of(),
                    new com.premiumcars.autoimport.AutoImportRunRepository.RemovedFacts(make, "M2", 2022, "PETROL",
                            50_000, null, new BigDecimal("20000"), null), true);
            autoImportRuns.addRemoved(runId, CarSource.AUTOWINI, null, "Out of filters unnamed", "out-of-filters-2",
                    "https://www.autowini.com/out-of-filters-2", false, List.of(),
                    com.premiumcars.autoimport.AutoImportRunRepository.RemovedFacts.NONE, true);
            int unrecognizedBefore = jdbcClient.sql("""
                    SELECT count(*) FROM auto_import_removed
                    WHERE source = 'AUTOWINI' AND make IS NULL AND NOT out_of_filters""")
                    .query(Integer.class).single();

            var report = removedReport.report(null, CarSource.AUTOWINI, com.premiumcars.autoimport.RemovedGroupBy.MODEL,
                    make, null, null);
            assertThat(report.total()).isEqualTo(1);
            assertThat(report.rows()).extracting(r -> r.model()).containsExactly("M1");
            assertThat(report.models()).containsExactly("M1");
            assertThat(report.unrecognized()).isEqualTo(unrecognizedBefore);
            assertThat(autoImportRuns.removed(runId)).hasSize(3);
        } finally {
            jdbcClient.sql("DELETE FROM auto_import_run WHERE id = :id").param("id", runId).update();
            jdbcClient.sql("DELETE FROM auto_import_brand WHERE source = 'AUTOWINI' AND code = 'TF3W'").update();
        }
    }

    @Test
    void testParse_UnknownGroupBy_ThrowsBadRequest() {
        assertThatThrownBy(() -> com.premiumcars.autoimport.RemovedGroupBy.parse("color"))
                .isInstanceOf(BadRequestException.class);
        assertThat(com.premiumcars.autoimport.RemovedGroupBy.parse(null))
                .isEqualTo(com.premiumcars.autoimport.RemovedGroupBy.MAKE);
        assertThat(com.premiumcars.autoimport.RemovedGroupBy.parse("model_year"))
                .isEqualTo(com.premiumcars.autoimport.RemovedGroupBy.MODEL_YEAR);
    }

    @Test
    void testPublishDrafts_HiddenAutotraderCars_OnlyThoseWithPriceAndPhotosPublished() {
        AdminCar ready = carService.createDraft(new ImportedCar("ca-ready-1", null,
                CarSpecs.builder().title("Honda CR-V Ready").make("Honda").model("CR-V").year(2021).build(),
                new BigDecimal("28000"), "CAD", List.of(), List.of()), CarSource.AUTOTRADER_CA,
                "https://www.autotrader.ca/offers/x-ca-ready-1");
        carImages.append(ready.id(), null, "https://cdn.example.com/ca-ready-1.jpg");
        AdminCar noPhoto = carService.createDraft(new ImportedCar("ca-nophoto-2", null,
                CarSpecs.builder().title("Honda CR-V No Photo").make("Honda").model("CR-V").year(2021).build(),
                new BigDecimal("28000"), "CAD", List.of(), List.of()), CarSource.AUTOTRADER_CA,
                "https://www.autotrader.ca/offers/x-ca-nophoto-2");

        int before = autoImportService.drafts(CarSource.AUTOTRADER_CA).count();
        var published = autoImportService.publishDrafts(CarSource.AUTOTRADER_CA);

        assertThat(before).isGreaterThanOrEqualTo(1);
        assertThat(published.count()).isEqualTo(before);
        assertThat(carService.getAdmin(ready.id()).status()).isEqualTo(CarStatus.PUBLISHED);
        assertThat(carService.getAdmin(noPhoto.id()).status()).isEqualTo(CarStatus.DRAFT);
        assertThat(autoImportService.drafts(CarSource.AUTOTRADER_CA).count()).isZero();
        carService.delete(ready.id());
        carService.delete(noPhoto.id());
    }

    private AdminCar orderTestCar(String title) {
        String ref = "IC" + UUID.randomUUID().toString().substring(0, 8);
        AdminCar car = carService.createDraft(new ImportedCar(ref, null,
                CarSpecs.builder().title(title).make("Kia").model("K5").year(2022).mileageKm(31000).build(),
                new BigDecimal("15000"), "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/goods/detail?listingId=" + ref);
        carService.changeStatus(car.id(), CarStatus.PUBLISHED);
        return carService.getAdmin(car.id());
    }

    private static com.premiumcars.order.OrderDtos.OrderRequest orderRequest(Long carId, String name, String vin,
            com.premiumcars.order.OrderStatus status) {
        return new com.premiumcars.order.OrderDtos.OrderRequest(carId,
                new com.premiumcars.order.Customer(" " + name + " ", "+359 888 123 456", "buyer@example.com",
                        "Sofia", "", "Firma OOD", null),
                vin, new BigDecimal("21000.50"), new BigDecimal("2000"), status, "MSKU1234567",
                LocalDate.of(2026, 11, 2), "first notes", null, null);
    }

    private static com.premiumcars.order.OrderDtos.OrderRequest leadRequest(Long carId, String phone,
            java.time.Instant nextContactAt) {
        return new com.premiumcars.order.OrderDtos.OrderRequest(carId,
                new com.premiumcars.order.Customer("Lead Buyer", phone, null, null, null, null, null), null, null,
                null, com.premiumcars.order.OrderStatus.LEAD, null, null, null, nextContactAt, null);
    }

    @Test
    void testReport_InquiriesAboutCarsAndSearches_CountsWhatTheyAskedAbout() {
        String make = "Mk" + UUID.randomUUID().toString().substring(0, 8);
        String ref = "IC" + UUID.randomUUID().toString().substring(0, 8);
        AdminCar car = carService.createDraft(new ImportedCar(ref, null,
                CarSpecs.builder().title(make + " Ev6 2023").make(make).model("Ev6").year(2023)
                        .fuelType(FuelType.HYBRID).engineCc(1598).engine("1.6 T-GDi").powerHp(230).build(),
                new BigDecimal("15000"), "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/goods/detail?listingId=" + ref);
        carService.changeStatus(car.id(), CarStatus.PUBLISHED);

        var aboutCar = inquiryService.create(new InquiryRequest(null, "0888100001", null, "Available?", car.id(),
                null, true, null));
        inquiryService.create(new InquiryRequest(null, "0888100002", null, "Търся: " + make + " Ev6, от 2021 г.",
                null, null, true, null, new com.premiumcars.inquiry.InquiryDtos.Wanted(make.toUpperCase(), " Ev6 ", 2021)));
        inquiryService.create(new InquiryRequest(null, "0888100003", null, "Търся: " + make + " Ev6 GT", null,
                null, true, null));

        var report = inquiryService.report(null, null);
        assertThat(report.byCarMakeModelYear()).filteredOn(c -> make.equals(c.make()))
                .extracting(c -> c.model() + ":" + c.key() + ":" + c.cars() + ":" + c.searches())
                .containsExactlyInAnyOrder("Ev6:2023:1:0", "Ev6:2021:0:1", "Ev6 GT:null:0:1");
        assertThat(report.byCarEngine()).anySatisfy(e -> {
            assertThat(e.fuel()).isEqualTo("HYBRID");
            assertThat(e.engineCc()).isEqualTo(1600);
        });

        carService.delete(car.id());
        String csv = new String(inquiryService.factsCsv(null, null), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFFid,created,kind,")
                .contains(aboutCar.id() + ",").contains(",CAR,," + make + ",Ev6,2023,HYBRID,1598,1.6 T-GDi,230,NEW,");
    }

    @Test
    void testRun_OlderInquiriesWithoutFacts_FilledFromTheirMessages() {
        String make = "Mk" + UUID.randomUUID().toString().substring(0, 8);
        orderTestCar(make + " anchor");
        jdbcClient.sql("UPDATE car SET make = :make WHERE title = :title")
                .param("make", make).param("title", make + " anchor").update();
        long search = jdbcClient.sql("INSERT INTO inquiry (name, phone, message, status, created_at) "
                        + "VALUES ('', '0888200001', :m, 'NEW', now()) RETURNING id")
                .param("m", "Търся: " + make.toLowerCase() + " Big Model, от 2020 г.")
                .query(Long.class).single();
        long other = jdbcClient.sql("INSERT INTO inquiry (name, phone, message, status, created_at) "
                        + "VALUES ('', '0888200002', 'Hello', 'NEW', now()) RETURNING id")
                .query(Long.class).single();

        assertThat(new com.premiumcars.inquiry.InquiryFactsBackfill(inquiryRepository).run())
                .isGreaterThanOrEqualTo(2);

        assertThat(jdbcClient.sql("SELECT car_kind || '|' || car_make || '|' || car_model || '|' || car_year "
                        + "FROM inquiry WHERE id = :id").param("id", search).query(String.class).single())
                .isEqualTo("SEARCH|" + make + "|Big Model|2020");
        assertThat(jdbcClient.sql("SELECT car_kind FROM inquiry WHERE id = :id").param("id", other)
                .query(String.class).single()).isEqualTo("UNKNOWN");
    }

    @Test
    void testChangeStatus_InquiryContacted_MakesOneLeadWithItsCarAndMessage() {
        AdminCar car = orderTestCar("Kia K5 Lead From Inquiry");
        var inquiry = inquiryService.create(new InquiryRequest("Maria", "0877 555 111", "maria@example.com",
                "Is it still available?", car.id(), null, true, null));

        var contacted = inquiryService.changeStatus(inquiry.id(), Inquiry.Status.CONTACTED, "admin");
        assertThat(contacted.orderId()).isNotNull();
        assertThat(contacted.orderStatus()).isEqualTo("LEAD");
        var lead = orderService.get(contacted.orderId());
        assertThat(lead.status()).isEqualTo(com.premiumcars.order.OrderStatus.LEAD);
        assertThat(lead.carId()).isNull();
        assertThat(lead.customer().name()).isEqualTo("Maria");
        assertThat(lead.customer().phone()).isEqualTo("0877 555 111");
        assertThat(lead.customer().email()).isEqualTo("maria@example.com");
        assertThat(lead.inquiry().id()).isEqualTo(inquiry.id());
        assertThat(lead.candidates()).singleElement().satisfies(c -> {
            assertThat(c.carId()).isEqualTo(car.id());
            assertThat(c.title()).isEqualTo("Kia K5 Lead From Inquiry");
            assertThat(c.carStatus()).isEqualTo(CarStatus.PUBLISHED);
        });
        assertThat(lead.contacts()).singleElement().satisfies(c -> {
            assertThat(c.kind()).isEqualTo(com.premiumcars.order.ContactKind.INQUIRY);
            assertThat(c.body()).isEqualTo("Is it still available?");
        });
        assertThat(carService.getAdmin(car.id()).status()).isEqualTo(CarStatus.PUBLISHED);
        assertThat(carService.hasOrder(car.id())).isFalse();
        assertThat(carService.orderedCarIds()).doesNotContain(car.id());

        assertThat(inquiryService.changeStatus(inquiry.id(), Inquiry.Status.CONTACTED, "admin").orderId())
                .isEqualTo(lead.id());
        assertThat(inquiryService.order(inquiry.id(), "admin").id()).isEqualTo(lead.id());

        orderService.delete(lead.id());
        carService.delete(car.id());
    }

    @Test
    void testChooseCandidate_LeadWithTwoCars_ChosenSoldOtherStaysAndInquiryClosed() {
        AdminCar first = orderTestCar("Kia K5 Candidate One");
        AdminCar second = orderTestCar("Kia K5 Candidate Two");
        var inquiry = inquiryService.create(new InquiryRequest("Petar", "0888 777 999", null, "Търся: Kia K5",
                null, null, true, null));
        var lead = inquiryService.order(inquiry.id(), "admin");
        lead = orderService.addCandidate(lead.id(), "Обява № " + first.id(), "admin");
        lead = orderService.addCandidate(lead.id(), "https://premiumcarsimport.bg/cars/" + second.slug(), "admin");
        long leadId = lead.id();
        assertThatThrownBy(() -> orderService.addCandidate(leadId, String.valueOf(first.id()), "admin"))
                .isInstanceOf(BadRequestException.class);
        assertThat(lead.candidates()).extracting(c -> c.carId()).containsExactly(first.id(), second.id());
        assertThat(carService.getAdmin(first.id()).status()).isEqualTo(CarStatus.PUBLISHED);

        long chosen = lead.candidates().get(1).id();
        var agreed = orderService.chooseCandidate(leadId, chosen, null);
        assertThat(agreed.status()).isEqualTo(com.premiumcars.order.OrderStatus.CONTRACT_SIGNED);
        assertThat(agreed.carId()).isEqualTo(second.id());
        assertThat(agreed.car().title()).isEqualTo("Kia K5 Candidate Two");
        assertThat(carService.getAdmin(second.id()).status()).isEqualTo(CarStatus.SOLD);
        assertThat(carService.getAdmin(first.id()).status()).isEqualTo(CarStatus.PUBLISHED);
        assertThat(agreed.candidates()).hasSize(2);
        assertThat(inquiryService.list(Inquiry.Status.CLOSED, 0, 100).items())
                .anySatisfy(i -> assertThat(i.id()).isEqualTo(inquiry.id()));
        assertThatThrownBy(() -> orderService.chooseCandidate(leadId, chosen,
                com.premiumcars.order.OrderStatus.LEAD)).isInstanceOf(BadRequestException.class);

        orderService.delete(leadId);
        carService.delete(first.id());
        carService.delete(second.id());
    }

    @Test
    void testChangeCar_AgreedOrderNewCar_NewSoldOldBackOnSiteAndNoted() {
        AdminCar first = orderTestCar("Kia Stinger Changed From");
        AdminCar second = orderTestCar("Kia Stinger Changed To");
        var order = orderService.create(orderRequest(first.id(), "Changing Buyer", null, null), "admin");
        assertThat(carService.getAdmin(first.id()).status()).isEqualTo(CarStatus.SOLD);

        var changed = orderService.changeCar(order.id(), "Обява № " + second.id(), true, "admin");

        assertThat(changed.status()).isEqualTo(com.premiumcars.order.OrderStatus.CONTRACT_SIGNED);
        assertThat(changed.carId()).isEqualTo(second.id());
        assertThat(changed.car().title()).isEqualTo("Kia Stinger Changed To");
        assertThat(carService.getAdmin(second.id()).status()).isEqualTo(CarStatus.SOLD);
        assertThat(carService.getAdmin(first.id()).status()).isEqualTo(CarStatus.PUBLISHED);
        assertThat(changed.candidates()).extracting(c -> c.carId()).containsExactly(first.id());
        assertThat(changed.contacts()).anySatisfy(c -> assertThat(c.body())
                .isEqualTo("Колата е сменена: Kia Stinger Changed From (Обява № " + first.id()
                        + ") → Kia Stinger Changed To (Обява № " + second.id() + "). Предишната е върната в сайта."));
        long orderId = order.id();
        assertThatThrownBy(() -> orderService.changeCar(orderId, String.valueOf(second.id()), true, "admin"))
                .isInstanceOf(BadRequestException.class);

        orderService.delete(orderId);
        carService.delete(first.id());
        carService.delete(second.id());
    }

    @Test
    void testChangeCar_KeepOldSoldOrLead_OldStaysSoldAndLeadRefused() {
        AdminCar first = orderTestCar("Kia Stinger Kept Sold");
        AdminCar second = orderTestCar("Kia Stinger Second Choice");
        var order = orderService.create(orderRequest(first.id(), "Keeping Buyer", null, null), "admin");

        orderService.changeCar(order.id(), String.valueOf(second.id()), false, "admin");

        assertThat(carService.getAdmin(first.id()).status()).isEqualTo(CarStatus.SOLD);
        var lead = orderService.create(leadRequest(null, "0899 222 333", null), "admin");
        long leadId = lead.id();
        assertThatThrownBy(() -> orderService.changeCar(leadId, String.valueOf(first.id()), true, "admin"))
                .isInstanceOf(BadRequestException.class);

        orderService.delete(leadId);
        orderService.delete(order.id());
        carService.delete(first.id());
        carService.delete(second.id());
    }

    @Test
    void testUpdate_AgreedOrderBackToLead_CarBecomesOfferedCar() {
        AdminCar car = orderTestCar("Kia K5 Back To Lead");
        var order = orderService.create(orderRequest(car.id(), "Undecided Buyer", null, null), "admin");

        var lead = orderService.update(order.id(), leadRequest(car.id(), "0899 000 111", null), "admin");

        assertThat(lead.status()).isEqualTo(com.premiumcars.order.OrderStatus.LEAD);
        assertThat(lead.carId()).isNull();
        assertThat(lead.candidates()).extracting(c -> c.carId()).containsExactly(car.id());
        assertThat(carService.hasOrder(car.id())).isFalse();
        var other = orderService.create(orderRequest(car.id(), "Decided Buyer", null, null), "admin");
        assertThat(other.carStatus()).isEqualTo(CarStatus.SOLD);

        orderService.delete(other.id());
        orderService.delete(lead.id());
        carService.delete(car.id());
    }

    @Test
    void testContactsAndFollowUps_LeadWithReminder_ListedAndCounted() {
        var lead = orderService.create(leadRequest(null, "+359 896 123 321",
                java.time.Instant.now().minusSeconds(3600)), "admin");
        long before = orderService.followUpCount();
        assertThat(before).isPositive();
        assertThat(orderService.list(null, null, true, 0, 100).items())
                .anySatisfy(o -> assertThat(o.id()).isEqualTo(lead.id()));

        var withNote = orderService.addContact(lead.id(), new com.premiumcars.order.OrderDtos.ContactRequest(
                com.premiumcars.order.ContactKind.CALL, " Will call back on Friday ", null), "admin");
        var entry = withNote.contacts().getFirst();
        assertThat(entry.body()).isEqualTo("Will call back on Friday");
        assertThat(entry.createdBy()).isEqualTo("admin");
        var edited = orderService.updateContact(lead.id(), entry.id(),
                new com.premiumcars.order.OrderDtos.ContactRequest(com.premiumcars.order.ContactKind.VIBER,
                        "Sent three offers", null));
        assertThat(edited.contacts().getFirst().kind()).isEqualTo(com.premiumcars.order.ContactKind.VIBER);
        assertThat(orderService.removeContact(lead.id(), entry.id()).contacts()).isEmpty();

        var twin = orderService.create(leadRequest(null, "0896123321", null), "admin");
        assertThat(orderService.get(twin.id()).otherOrderIds()).contains(lead.id());

        orderService.update(lead.id(), leadRequest(null, "+359 896 123 321", null), "admin");
        assertThat(orderService.followUpCount()).isEqualTo(before - 1);

        orderService.delete(twin.id());
        orderService.delete(lead.id());
    }

    @Test
    void testCreate_OrderForCar_TakesSnapshotMarksCarSoldAndReadsBack() {
        AdminCar car = orderTestCar("Kia K5 Order Snapshot");
        var order = orderService.create(orderRequest(car.id(), "Ivan Petrov", " knadg81gbkt000001 ", null), "admin");

        assertThat(order.carId()).isEqualTo(car.id());
        assertThat(order.status()).isEqualTo(com.premiumcars.order.OrderStatus.CONTRACT_SIGNED);
        assertThat(order.car().title()).isEqualTo("Kia K5 Order Snapshot");
        assertThat(order.car().slug()).isEqualTo(car.slug());
        assertThat(order.car().make()).isEqualTo("Kia");
        assertThat(order.car().year()).isEqualTo(2022);
        assertThat(order.car().mileageKm()).isEqualTo(31000);
        assertThat(order.car().source()).isEqualTo(CarSource.AUTOWINI);
        assertThat(order.car().sourceUrl()).isEqualTo(car.sourceUrl());
        assertThat(order.car().priceEur()).isEqualTo(carRepository.findById(car.id()).orElseThrow().totalPriceEur());
        assertThat(order.carStatus()).isEqualTo(CarStatus.SOLD);
        assertThat(order.customer().name()).isEqualTo("Ivan Petrov");
        assertThat(order.customer().idNumber()).isNull();
        assertThat(order.vin()).isEqualTo("KNADG81GBKT000001");
        assertThat(order.agreedPriceEur()).isEqualByComparingTo("21000.50");
        assertThat(order.contractDate()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(order.createdBy()).isEqualTo("admin");
        assertThat(order.documents()).isEmpty();
        assertThat(carService.getAdmin(car.id()).status()).isEqualTo(CarStatus.SOLD);
        assertThat(carService.getAdmin(car.id()).orderId()).isEqualTo(order.id());

        var changed = orderService.update(order.id(), new com.premiumcars.order.OrderDtos.OrderRequest(car.id(),
                null, null, null, null, com.premiumcars.order.OrderStatus.SHIPPED, null, null, "  ", null, null));
        assertThat(changed.status()).isEqualTo(com.premiumcars.order.OrderStatus.SHIPPED);
        assertThat(changed.customer().name()).isNull();
        assertThat(changed.notes()).isNull();
        assertThat(changed.car().title()).isEqualTo("Kia K5 Order Snapshot");

        orderService.delete(order.id());
        assertThatThrownBy(() -> orderService.get(order.id())).isInstanceOf(NotFoundException.class);
        assertThat(carService.getAdmin(car.id()).orderId()).isNull();
        carService.delete(car.id());
    }

    @Test
    void testCreate_CarWithActiveOrder_ThrowsBadRequestUntilCancelled() {
        AdminCar car = orderTestCar("Kia K5 One Order");
        var first = orderService.create(orderRequest(car.id(), "First Buyer", null, null), "admin");

        assertThatThrownBy(() -> orderService.create(orderRequest(car.id(), "Second Buyer", null, null), "admin"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("already has an order");
        assertThatThrownBy(() -> orderService.create(orderRequest(null, "No Car", null, null), "admin"))
                .isInstanceOf(BadRequestException.class);

        orderService.update(first.id(), orderRequest(car.id(), "First Buyer", null,
                com.premiumcars.order.OrderStatus.CANCELLED));
        assertThat(carService.getAdmin(car.id()).status()).isEqualTo(CarStatus.SOLD);
        var second = orderService.create(orderRequest(car.id(), "Second Buyer", null, null), "admin");
        assertThat(carService.getAdmin(car.id()).orderId()).isEqualTo(second.id());
        assertThat(orderService.lookupCar("№ " + car.id()).activeOrderId()).isEqualTo(second.id());

        assertThatThrownBy(() -> orderService.update(first.id(), orderRequest(car.id(), "First Buyer", null,
                com.premiumcars.order.OrderStatus.PAID))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> jdbcClient.sql("""
                        INSERT INTO customer_order (car_id, status) VALUES (:carId, 'PAID')""")
                .param("carId", car.id()).update())
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);

        orderService.delete(first.id());
        orderService.delete(second.id());
        carService.delete(car.id());
    }

    @Test
    void testList_SearchText_FindsByCustomerPhoneVinCarNumberAndLink() {
        AdminCar car = orderTestCar("Kia K5 Searchable");
        String name = "Searchable " + UUID.randomUUID().toString().substring(0, 6);
        var order = orderService.create(orderRequest(car.id(), name, "KNASEARCH0000001", null), "admin");

        for (String q : new String[]{name, "searchable", "0888123456".substring(1), "knasearch", "MSKU1234567",
                String.valueOf(car.id()), "Обява № " + car.id(), "https://premiumcarsimport.bg/cars/" + car.slug(),
                "buyer@example", "firma ood"}) {
            assertThat(orderService.list(null, q, 0, 100).items())
                    .as(q).extracting(com.premiumcars.order.OrderDtos.OrderSummary::id).contains(order.id());
        }
        assertThat(orderService.list(com.premiumcars.order.OrderStatus.DELIVERED, name, 0, 20).items()).isEmpty();
        assertThat(orderService.list(com.premiumcars.order.OrderStatus.CONTRACT_SIGNED, name, 0, 20).totalItems())
                .isEqualTo(1);
        assertThat(orderService.list(null, "no-such-customer-50%_", 0, 20).items()).isEmpty();
        assertThat(orderService.list(null, null, 0, 20).items().getFirst().id()).isEqualTo(order.id());

        orderService.delete(order.id());
        carService.delete(car.id());
    }

    @Test
    void testDelete_CarWithOrderByAdmin_OrderKeepsSnapshotAndDocumentsGoWithOrder() {
        AdminCar car = orderTestCar("Kia K5 Deleted Later");
        var order = orderService.create(orderRequest(car.id(), "Kept Buyer", null, null), "admin");
        long docId = orderDocuments.insert(order.id(), com.premiumcars.order.DocumentKind.OTHER, "Power of attorney",
                "poa.pdf", "application/pdf", 1234L, null, "admin");
        assertThat(orderService.get(order.id()).documents()).singleElement()
                .satisfies(d -> assertThat(d.id()).isEqualTo(docId))
                .satisfies(d -> assertThat(d.kind()).isEqualTo(com.premiumcars.order.DocumentKind.OTHER))
                .satisfies(d -> assertThat(d.fileName()).isEqualTo("poa.pdf"));
        assertThat(orderService.list(null, "Kept Buyer", 0, 20).items().getFirst().documentCount()).isEqualTo(1);

        assertThat(carService.deleteUnlessOrdered(car.id())).isFalse();
        assertThat(carService.getAdmin(car.id()).id()).isEqualTo(car.id());

        carService.delete(car.id());
        var kept = orderService.get(order.id());
        assertThat(kept.carId()).isNull();
        assertThat(kept.carStatus()).isNull();
        assertThat(kept.car().title()).isEqualTo("Kia K5 Deleted Later");
        assertThat(kept.car().slug()).isEqualTo(car.slug());

        assertThat(orderDocuments.delete(order.id(), docId)).isTrue();
        orderDocuments.insert(order.id(), com.premiumcars.order.DocumentKind.CONTRACT, null, "contract.pdf",
                "application/pdf", 99L, null, "admin");
        orderService.delete(order.id());
        assertThat(orderDocuments.findByOrder(order.id())).isEmpty();
    }

    @Test
    void testLookupCar_NumberOrSiteLink_FindsCar() {
        AdminCar car = orderTestCar("Kia K5 Lookup");
        assertThat(orderService.lookupCar(String.valueOf(car.id())).slug()).isEqualTo(car.slug());
        assertThat(orderService.lookupCar("https://premiumcarsimport.bg/cars/" + car.slug() + "?utm_source=fb")
                .id()).isEqualTo(car.id());
        assertThat(orderService.lookupCar("#" + car.id()).activeOrderId()).isNull();
        assertThatThrownBy(() -> orderService.lookupCar("Kia K5")).isInstanceOf(NotFoundException.class);
        carService.delete(car.id());
    }

    @Test
    void testFindStored_CarWithOrder_LeftOutAndLinkedPhotoStoredOnce() {
        String ref = "ord" + UUID.randomUUID().toString().substring(0, 8);
        AdminCar car = carService.createDraft(new ImportedCar(ref, null, CarSpecs.builder().title("BYD Kept Photos")
                .build(), new BigDecimal("15000"), "USD", List.of(), List.of()), CarSource.GUAZI,
                "https://en.guazi.com/products/byd-kept-photos-" + ref + ".html");
        long stored = carImages.append(car.id(), "cars/" + car.id() + "/kept.jpg", "http://127.0.0.1:1/kept.jpg");
        long linked = carImages.append(car.id(), null, "http://127.0.0.1:1/linked.jpg");
        assertThat(carImages.findStored(List.of("GUAZI"))).extracting(CarImage::id).contains(stored);

        var order = orderService.create(orderRequest(car.id(), "Photo Buyer", null, null), "admin");
        assertThat(carImages.findStored(List.of("GUAZI"))).extracting(CarImage::id).doesNotContain(stored);
        assertThat(orderPhotoKeeper.keep(car.id())).isZero();

        assertThat(carImages.storeLinked(linked, "cars/" + car.id() + "/linked.jpg")).isTrue();
        assertThat(carImages.storeLinked(linked, "cars/" + car.id() + "/again.jpg")).isFalse();
        assertThat(carImages.findById(linked).orElseThrow().storagePath()).isEqualTo("cars/" + car.id() + "/linked.jpg");

        orderService.delete(order.id());
        jdbcClient.sql("UPDATE car_image SET storage_path = NULL WHERE car_id = :id").param("id", car.id()).update();
        carService.delete(car.id());
    }

    @Test
    void testDelete_CarWithOrderByAdmin_PhotoFilesStayUntilOrderDeleted() {
        AdminCar car = orderTestCar("Kia K5 Kept Files");
        String first = photoStorage.store("cars/" + car.id(), new byte[] {1, 2, 3}, "jpg");
        String second = photoStorage.store("cars/" + car.id(), new byte[] {4, 5, 6}, "jpg");
        carImages.append(car.id(), first, "http://127.0.0.1:1/1.jpg");
        carImages.append(car.id(), second, "http://127.0.0.1:1/2.jpg");
        var order = orderService.create(orderRequest(car.id(), "Photo Keeper", null, null), "admin");
        assertThat(orderService.get(order.id()).carPhotos()).hasSize(2);

        carService.delete(car.id());
        assertThat(photoStorage.read(first)).containsExactly(1, 2, 3);
        var kept = orderService.get(order.id());
        assertThat(kept.carId()).isNull();
        assertThat(kept.carPhotos()).containsExactly(photoStorage.publicUrl(first), photoStorage.publicUrl(second));

        orderService.delete(order.id());
        assertThatThrownBy(() -> photoStorage.read(first)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> photoStorage.read(second)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void testDelete_CarWithoutOrder_PhotoFilesDeleted() {
        AdminCar car = orderTestCar("Kia K5 No Order");
        String path = photoStorage.store("cars/" + car.id(), new byte[] {7}, "jpg");
        carImages.append(car.id(), path, "http://127.0.0.1:1/1.jpg");
        carService.delete(car.id());
        assertThatThrownBy(() -> photoStorage.read(path)).isInstanceOf(RuntimeException.class);
    }
}
