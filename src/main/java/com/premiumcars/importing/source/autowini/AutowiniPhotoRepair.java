package com.premiumcars.importing.source.autowini;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.premiumcars.autoimport.AutoImportInstance;
import com.premiumcars.catalog.domain.CarImage;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.repo.CarImageRepository;
import com.premiumcars.catalog.repo.CarRepository;
import com.premiumcars.catalog.repo.CarRepository.LinkedCar;
import com.premiumcars.importing.ImportService;
import com.premiumcars.importing.SourceBlockedException;

/**
 * Adds the missing photos to the autowini cars imported with only 5 (from 10 Dec 2026 autowini's listing page carries
 * only the first 5 photos; the rest come from its API with a login token, {@link AutowiniClient#itemImages}). In the
 * background after startup, on the server that runs autowini's automatic import: each car's listing photos are asked
 * from the API and the ones it lacks are added after its own, up to 20 (the automatic import's limit then). A car whose listing
 * has 5 photos (or is gone) is asked again on the next start. Off with
 * {@code app.importer.repair-autowini-photos=false} (tests).
 */
@Component
public class AutowiniPhotoRepair {

    private static final Logger log = LoggerFactory.getLogger(AutowiniPhotoRepair.class);
    static final int SHORT = 5;
    /** The cars are filled up to the automatic import's limit when they were imported (it is 30 since). */
    static final int FILL_TO = 20;
    static final java.time.Instant SINCE = LocalDate.of(2026, 12, 10).atStartOfDay(ZoneId.of("Europe/Sofia"))
            .toInstant();

    private final CarRepository cars;
    private final CarImageRepository images;
    private final AutowiniClient client;
    private final ImportService importService;
    private final AutoImportInstance instance;
    private final boolean enabled;

    public AutowiniPhotoRepair(CarRepository cars, CarImageRepository images, AutowiniClient client,
                               ImportService importService, AutoImportInstance instance,
                               @Value("${app.importer.repair-autowini-photos:true}") boolean enabled) {
        this.cars = cars;
        this.images = images;
        this.client = client;
        this.importService = importService;
        this.instance = instance;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (enabled && instance.runsHere(CarSource.AUTOWINI)) {
            Thread.ofVirtual().name("autowini-photo-repair").start(this::run);
        }
    }

    void run() {
        List<LinkedCar> todo;
        try {
            todo = cars.findWithPhotoCount(CarSource.AUTOWINI, SINCE, SHORT);
        } catch (RuntimeException e) {
            log.warn("autowini photo repair: could not list the cars", e);
            return;
        }
        if (todo.isEmpty()) {
            return;
        }
        log.info("autowini photo repair: {} cars with {} photos", todo.size(), SHORT);
        int repaired = 0;
        int added = 0;
        int failed = 0;
        for (LinkedCar car : todo) {
            try {
                int n = repair(car);
                if (n > 0) {
                    repaired++;
                    added += n;
                }
            } catch (SourceBlockedException e) {
                log.warn("autowini photo repair stopped after {} cars: {}; the rest on the next start", repaired,
                        e.getMessage());
                return;
            } catch (RuntimeException e) {
                failed++;
                log.info("autowini photo repair: car {} ({}) not done: {}", car.id(), car.sourceUrl(), e.getMessage());
            }
            if (repaired > 0 && repaired % 100 == 0) {
                log.info("autowini photo repair: {} of {} cars, {} photos added", repaired, todo.size(), added);
            }
            if (!pause(instance.queuePause())) {
                return;
            }
        }
        log.info("autowini photo repair done: {} cars got {} photos, {} failed, {} unchanged", repaired, added,
                failed, todo.size() - repaired - failed);
    }

    /** The photos added to the car (0 when its listing has no more). */
    int repair(LinkedCar car) {
        String id = AutowiniPageParser.itemId(car.sourceUrl());
        if (id == null) {
            return 0;
        }
        AutowiniClient.ItemImages listing = client.itemImages(id);
        if (listing == null || listing.urls().size() <= SHORT) {
            return 0;
        }
        List<CarImage> have = images.findByCarId(car.id());
        List<String> missing = missing(have, listing.urls(), FILL_TO - have.size());
        return missing.isEmpty() ? 0 : importService.appendPhotos(car.id(), car.sourceUrl(), missing);
    }

    /** The listing's photos the car does not have (by photo, any size), in the listing's order, at most {@code room}. */
    static List<String> missing(List<CarImage> have, List<String> listing, int room) {
        if (room <= 0) {
            return List.of();
        }
        Set<String> keys = new HashSet<>();
        for (CarImage img : have) {
            if (img.sourceUrl() != null) {
                keys.add(AutowiniSourceAdapter.photoKey(img.sourceUrl()));
            }
        }
        return listing.stream().filter(u -> !keys.contains(AutowiniSourceAdapter.photoKey(u))).limit(room).toList();
    }

    private static boolean pause(Duration d) {
        if (d.isZero() || d.isNegative()) {
            return true;
        }
        try {
            Thread.sleep(d);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
