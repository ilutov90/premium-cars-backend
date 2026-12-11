package com.premiumcars.suggestion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.marketplace.ModelNames;
import com.premiumcars.media.ImageStorage;
import com.premiumcars.suggestion.SuggestionDtos.Item;
import com.premiumcars.suggestion.SuggestionDtos.SourceSuggestions;
import com.premiumcars.suggestion.SuggestionDtos.Suggestions;
import com.premiumcars.suggestion.SuggestionRepository.CarRow;
import com.premiumcars.suggestion.SuggestionRepository.NameCount;
import com.premiumcars.suggestion.SuggestionRepository.NewSuggestion;

/**
 * Post suggestions: per source site, up to {@value #PER_SOURCE} published cars never posted through the panel that
 * are cheap for their model and of a model in demand. A car qualifies with photos, a final price, at most
 * {@value #MAX_KM} km, nothing scheduled for it and not dismissed in the last {@value #DISMISS_DAYS} days (unless its
 * price dropped below the price then). Its comparison set is the site's published cars of the same make + model
 * ({@link ModelNames#key}) and year +-1, posted ones included: it must be among the {@value #CHEAPEST} cheapest and,
 * in a set of two or more, below the average but not under half of it (a suspicious price).
 * <p>
 * Score = (demand + 0.5) x (1 + 3 x below-average share) x 1.2 when its price dropped in the last 7 days, with
 * demand = 3 ln(1 + inquiries) + 2 ln(1 + posted cars) + ln(1 + removed listings) of the model in the last 90 days
 * (an inquiry naming only the make counts half for each of its models). At most {@value #PER_MODEL} cars per model.
 * Refreshed every morning (and once after startup when there are none); reading leaves out the cars posted,
 * scheduled, dismissed or taken off the site since.
 */
@Service
public class SuggestionService {

    private static final Logger log = LoggerFactory.getLogger(SuggestionService.class);

    static final int PER_SOURCE = 25;
    static final int PER_MODEL = 2;
    static final int CHEAPEST = 3;
    static final int MAX_KM = 200_000;
    static final int DISMISS_DAYS = 30;
    static final Duration DEMAND_PERIOD = Duration.ofDays(90);
    static final Duration PRICE_DROP_PERIOD = Duration.ofDays(7);

    private final SuggestionRepository repo;
    private final ImageStorage storage;
    private final boolean backgroundJobs;
    private final boolean refreshAtStartup;

    public SuggestionService(SuggestionRepository repo, ImageStorage storage,
                             @Value("${app.background-jobs:true}") boolean backgroundJobs,
                             @Value("${app.suggestions.refresh-at-startup:true}") boolean refreshAtStartup) {
        this.repo = repo;
        this.storage = storage;
        this.backgroundJobs = backgroundJobs;
        this.refreshAtStartup = refreshAtStartup;
    }

    @Scheduled(cron = "${app.suggestions.cron:0 30 7 * * *}", zone = "Europe/Sofia")
    public void daily() {
        if (backgroundJobs) {
            refreshLogged();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void afterStartup() {
        if (backgroundJobs && refreshAtStartup) {
            Thread.ofVirtual().name("post-suggestions").start(() -> {
                if (repo.isEmpty()) {
                    refreshLogged();
                }
            });
        }
    }

    private void refreshLogged() {
        try {
            refresh();
        } catch (RuntimeException e) {
            log.warn("Post suggestions not refreshed: {}", e.toString());
        }
    }

    /** Works out every source's suggestions again and replaces the stored ones. */
    public synchronized void refresh() {
        Instant now = Instant.now();
        List<CarRow> cars = repo.publishedCars(dismissedSince(now));
        Demand demand = demand(now.minus(DEMAND_PERIOD));
        Map<Long, BigDecimal> drops = repo.priceDrops(now.minus(PRICE_DROP_PERIOD));

        Map<String, List<CarRow>> bySiteModel = new HashMap<>();
        for (CarRow car : cars) {
            bySiteModel.computeIfAbsent(car.source() + '|' + modelKey(car.make(), car.model()), k -> new ArrayList<>())
                    .add(car);
        }
        List<NewSuggestion> out = new ArrayList<>();
        for (CarSource source : CarSource.values()) {
            out.addAll(forSource(source.name(), cars, bySiteModel, demand, drops));
        }
        repo.replaceAll(out, now);
        log.info("Post suggestions refreshed: {} cars", out.size());
    }

    private record Scored(CarRow car, String key, double score, int inquiries, int posted, int removed,
                          BigDecimal avg, BigDecimal belowPct, BigDecimal drop) {
    }

    private static List<NewSuggestion> forSource(String source, List<CarRow> cars,
                                                 Map<String, List<CarRow>> bySiteModel, Demand demand,
                                                 Map<Long, BigDecimal> drops) {
        List<Scored> scored = new ArrayList<>();
        for (CarRow car : cars) {
            if (!source.equals(car.source()) || !eligible(car)) {
                continue;
            }
            String key = modelKey(car.make(), car.model());
            List<CarRow> set = bySiteModel.get(source + '|' + key).stream()
                    .filter(o -> car.year() == null || (o.year() != null && Math.abs(o.year() - car.year()) <= 1))
                    .toList();
            long cheaper = set.stream().filter(o -> o.priceEur().compareTo(car.priceEur()) < 0).count();
            if (cheaper >= CHEAPEST) {
                continue;
            }
            BigDecimal avg = null;
            double below = 0;
            if (set.size() >= 2) {
                double mean = set.stream().mapToDouble(o -> o.priceEur().doubleValue()).average().orElse(0);
                double price = car.priceEur().doubleValue();
                if (mean <= 0 || price >= mean || price < mean / 2) {
                    continue;
                }
                avg = BigDecimal.valueOf(mean).setScale(2, RoundingMode.HALF_UP);
                below = (mean - price) / mean * 100;
            }
            BigDecimal belowPct = BigDecimal.valueOf(below).setScale(1, RoundingMode.HALF_UP);
            BigDecimal drop = drops.get(car.id());
            double weightedInquiries = demand.exact(key) + demand.makeOnly(car.make()) / 2.0;
            int posted = demand.posted.getOrDefault(key, 0);
            int removed = demand.removed.getOrDefault(key, 0);
            double demandScore = 3 * Math.log1p(weightedInquiries) + 2 * Math.log1p(posted) + Math.log1p(removed);
            double score = (demandScore + 0.5) * (1 + below / 100 * 3) * (drop != null ? 1.2 : 1);
            scored.add(new Scored(car, key, score, demand.exact(key) + demand.makeOnly(car.make()), posted,
                    removed, avg, belowPct, drop));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing(s -> s.car().priceEur())
                .thenComparingLong(s -> s.car().id()));
        Map<String, Integer> perModel = new HashMap<>();
        List<NewSuggestion> out = new ArrayList<>();
        for (Scored s : scored) {
            if (out.size() >= PER_SOURCE) {
                break;
            }
            if (perModel.merge(s.key(), 1, Integer::sum) > PER_MODEL) {
                continue;
            }
            out.add(new NewSuggestion(source, s.car().id(), out.size() + 1, s.score(), s.inquiries(), s.posted(),
                    s.removed(), s.avg(), s.belowPct(), s.drop()));
        }
        return out;
    }

    private static boolean eligible(CarRow car) {
        return car.hasImage() && !car.posted() && !car.scheduled() && !car.dismissed()
                && (car.mileageKm() == null || car.mileageKm() <= MAX_KM)
                && !ModelNames.key(car.make()).isEmpty();
    }

    /** The model's demand counts, keyed by {@link #modelKey}; inquiries naming only the make by the make's key. */
    private record Demand(Map<String, Integer> inquiries, Map<String, Integer> makeInquiries,
                          Map<String, Integer> posted, Map<String, Integer> removed) {

        int exact(String key) {
            return inquiries.getOrDefault(key, 0);
        }

        int makeOnly(String make) {
            return makeInquiries.getOrDefault(ModelNames.key(make), 0);
        }
    }

    private Demand demand(Instant since) {
        Map<String, Integer> inquiries = new HashMap<>();
        Map<String, Integer> makeInquiries = new HashMap<>();
        for (NameCount c : repo.inquiries(since)) {
            if (ModelNames.key(c.model()).isEmpty()) {
                makeInquiries.merge(ModelNames.key(c.make()), c.count(), Integer::sum);
            } else {
                inquiries.merge(modelKey(c.make(), c.model()), c.count(), Integer::sum);
            }
        }
        return new Demand(inquiries, makeInquiries, byModel(repo.posted(since)), byModel(repo.removed(since)));
    }

    private static Map<String, Integer> byModel(List<NameCount> counts) {
        Map<String, Integer> out = new HashMap<>();
        for (NameCount c : counts) {
            out.merge(modelKey(c.make(), c.model()), c.count(), Integer::sum);
        }
        return out;
    }

    /** Make + model without case, accents, spaces or dashes: "Santa Fe" = "santa-fe". */
    static String modelKey(String make, String model) {
        return ModelNames.key(make) + '|' + ModelNames.key(model);
    }

    /** The stored suggestions still worth posting, per source site. */
    public Suggestions list() {
        Instant now = Instant.now();
        Map<String, List<Item>> bySource = new LinkedHashMap<>();
        for (CarSource source : CarSource.values()) {
            bySource.put(source.name(), new ArrayList<>());
        }
        for (SuggestionRepository.ItemRow r : repo.items(dismissedSince(now))) {
            bySource.computeIfAbsent(r.source(), k -> new ArrayList<>()).add(new Item(r.carId(), r.slug(),
                    r.title(), r.make(), r.model(), r.year(), r.mileageKm(), r.fuelType(), r.priceEur(),
                    imageUrl(r.coverRef()), r.rank(), r.score(), r.inquiries(), r.posted(), r.removed(),
                    r.modelAvgPriceEur(), r.belowAvgPct(), r.priceDropEur()));
        }
        List<SourceSuggestions> sources = bySource.entrySet().stream()
                .filter(e -> !e.getValue().isEmpty())
                .map(e -> new SourceSuggestions(e.getKey(), e.getValue()))
                .toList();
        return new Suggestions(repo.generatedAt().orElse(null), sources);
    }

    /** "Not now" for a car: left out for {@value #DISMISS_DAYS} days unless its price drops below today's. */
    public void dismiss(long carId, String by) {
        if (!repo.dismiss(carId, by, Instant.now())) {
            throw new NotFoundException("Car not found: " + carId);
        }
    }

    private static Instant dismissedSince(Instant now) {
        return now.minus(Duration.ofDays(DISMISS_DAYS));
    }

    private String imageUrl(String ref) {
        if (ref == null) {
            return null;
        }
        return ref.startsWith("s:") ? storage.publicUrl(ref.substring(2)) : ref.substring(2);
    }
}
