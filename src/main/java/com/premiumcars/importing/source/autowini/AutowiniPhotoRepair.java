package com.premiumcars.importing.source.autowini;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.premiumcars.autoimport.AutoImportInstance;
import com.premiumcars.autoimport.AutoImportRunner;
import com.premiumcars.catalog.domain.CarImage;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.repo.CarImageRepository;
import com.premiumcars.catalog.repo.CarPhotoGapRepository;
import com.premiumcars.catalog.repo.CarPhotoGapRepository.Due;
import com.premiumcars.importing.ImportService;
import com.premiumcars.importing.SourceBlockedException;

/**
 * Completes the autowini cars that were imported with fewer photos than their listing has ({@code car_photo_gap}):
 * autowini shows visitors the first 5 only, the rest need its sign-in ({@link AutowiniClient#itemImages}). Every few
 * minutes, on the server that runs autowini's automatic import and not while its run reads the site, the cars whose
 * turn it is have their listing's photos asked again and the ones they lack are added after their own, up to the
 * automatic import's limit. A car is never given up: it is asked again after 1 hour, 6 hours, then daily, until it has
 * them or its listing is gone (the car is deleted then). Nothing is asked while the sign-in does not work. Off with
 * {@code app.importer.repair-autowini-photos=false} (tests).
 */
@Component
public class AutowiniPhotoRepair {

    private static final Logger log = LoggerFactory.getLogger(AutowiniPhotoRepair.class);
    /** The automatic import's limit. */
    static final int FILL_TO = 30;
    static final int BATCH = 500;
    /** So many cars in a row whose photos all failed to download: autowini refuses the server, the rest waits. */
    static final int NOTHING_DOWNLOADED = 3;

    private final CarPhotoGapRepository gaps;
    private final CarImageRepository images;
    private final AutowiniClient client;
    private final ImportService importService;
    private final AutoImportInstance instance;
    private final AutoImportRunner runner;
    private final boolean enabled;
    private final AtomicBoolean busy = new AtomicBoolean();

    public AutowiniPhotoRepair(CarPhotoGapRepository gaps, CarImageRepository images, AutowiniClient client,
                               ImportService importService, AutoImportInstance instance, AutoImportRunner runner,
                               @Value("${app.importer.repair-autowini-photos:true}") boolean enabled) {
        this.gaps = gaps;
        this.images = images;
        this.client = client;
        this.importService = importService;
        this.instance = instance;
        this.runner = runner;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.importer.repair-autowini-photos-delay:PT10M}", initialDelayString = "PT2M")
    public void start() {
        if (enabled && instance.runsHere(CarSource.AUTOWINI) && busy.compareAndSet(false, true)) {
            Thread.ofVirtual().name("autowini-photo-repair").start(() -> {
                try {
                    run();
                } catch (RuntimeException e) {
                    log.warn("autowini photo repair stopped", e);
                } finally {
                    busy.set(false);
                }
            });
        }
    }

    void run() {
        if (runner.running(CarSource.AUTOWINI)) {
            return;
        }
        List<Due> todo = gaps.due(CarSource.AUTOWINI, BATCH);
        int completed = 0;
        int added = 0;
        int tried = 0;
        int refused = 0;
        for (Due car : todo) {
            if (runner.running(CarSource.AUTOWINI) || !client.signIn()) {
                break;
            }
            tried++;
            try {
                Result r = repair(car);
                added += r.added();
                completed += r.complete() ? 1 : 0;
                refused = r.refused() ? refused + 1 : 0;
                if (refused >= NOTHING_DOWNLOADED) {
                    log.warn("autowini photo repair stops: no photo of {} cars in a row downloaded", refused);
                    break;
                }
            } catch (SourceBlockedException e) {
                log.warn("autowini photo repair stops: {}", e.getMessage());
                break;
            } catch (RuntimeException e) {
                log.info("autowini photo repair: car {} not done: {}", car.carId(), e.getMessage());
                gaps.failed(car.carId(), null, e.getMessage(), nextTry(car.attempts()));
            }
            if (!pause(instance.queuePause())) {
                break;
            }
        }
        if (tried > 0) {
            log.info("autowini photo repair: {} cars asked, {} completed, {} photos added", tried, completed, added);
        }
    }

    /** @param refused photos were asked and none downloaded */
    record Result(int added, boolean complete, boolean refused) {
    }

    Result repair(Due car) {
        String id = AutowiniPageParser.itemId(car.sourceUrl());
        AutowiniClient.ItemImages listing = id == null ? null : client.itemImages(id);
        if (listing == null) {
            gaps.failed(car.carId(), null, "autowini did not answer with photos", nextTry(car.attempts()));
            return new Result(0, false, false);
        }
        List<CarImage> have = images.findByCarId(car.carId());
        List<String> missing = missing(have, listing.urls(), FILL_TO - have.size());
        int added = missing.isEmpty() ? 0 : importService.appendPhotos(car.carId(), car.sourceUrl(), missing);
        boolean shownAll = listing.urls().size() >= Math.min(listing.total(), FILL_TO);
        if (shownAll && added == missing.size()) {
            if (added == 0) {
                gaps.remove(car.carId());
            } else {
                gaps.completed(car.carId(), listing.total());
            }
            return new Result(added, true, false);
        }
        gaps.failed(car.carId(), listing.total(), shownAll
                ? "Downloaded " + added + " of " + missing.size() + " missing photos"
                : "autowini showed " + listing.urls().size() + " of " + listing.total() + " photos",
                nextTry(car.attempts()));
        return new Result(added, false, added == 0 && !missing.isEmpty());
    }

    /** @param attempts how many failed before this one */
    static Instant nextTry(int attempts) {
        return Instant.now().plus(Duration.ofHours(attempts == 0 ? 1 : attempts == 1 ? 6 : 24));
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
