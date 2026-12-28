package com.premiumcars.autoimport;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.premiumcars.catalog.domain.CarSource;

/**
 * This server's part in the automatic import, from its own configuration (not the database, which both servers
 * share): whether this server runs it (the nightly run, "run now", the queue, the preview), and how gently it reads
 * the sites. Only one server may run it at a time; the other one leaves it alone (app.auto-import.enabled=false), e.g.
 * production while an admin's laptop does the import against the production database (premium-cars-infra
 * "local-worker"). The sites can also be shared out: {@code app.auto-import.sources} lists the sites this server
 * imports (empty = all), e.g. production AUTOWINI,AUTOTRADER_CA and the laptop GUAZI; never the same site on both.
 *
 * @param enabled          this server runs the automatic import
 * @param searchPause      at least this long between two requests to a site's search
 * @param guaziSearchPause the same for guazi's search, which blocks the server's address sooner: longer
 * @param queuePause       at least this long between two imported listings of a site's queue
 * @param refusedWaits     how long a run waits, one wait after another (one budget per run), before it reads again
 *                         a make the site refused (a bot check); empty = never waits
 * @param failedWait       how long a run waits, after its other makes, before it reads once more the makes that failed
 *                         without a refusal (the site or the browser did not answer)
 * @param sources          the sites this server imports; empty = all of them
 */
@Component
public record AutoImportInstance(boolean enabled, Duration searchPause, Duration guaziSearchPause,
                                 Duration queuePause, List<Duration> refusedWaits, Duration failedWait,
                                 Set<CarSource> sources) {

    @Autowired
    public AutoImportInstance(@Value("${app.auto-import.enabled:true}") boolean enabled,
                              @Value("${app.auto-import.search-pause:PT2S}") Duration searchPause,
                              @Value("${app.auto-import.guazi-search-pause:PT3S}") Duration guaziSearchPause,
                              @Value("${app.auto-import.queue-pause:PT1S}") Duration queuePause,
                              @Value("${app.auto-import.refused-waits:PT30M,PT1H,PT2H}") List<Duration> refusedWaits,
                              @Value("${app.auto-import.failed-wait:PT5M}") Duration failedWait,
                              @Value("${app.auto-import.sources:}") List<String> sources) {
        this(enabled, searchPause, guaziSearchPause, queuePause, refusedWaits, failedWait, parse(sources));
    }

    public AutoImportInstance(boolean enabled, Duration searchPause, Duration guaziSearchPause, Duration queuePause,
                              List<Duration> refusedWaits, Duration failedWait, Set<CarSource> sources) {
        this.enabled = enabled;
        this.searchPause = searchPause;
        this.guaziSearchPause = guaziSearchPause;
        this.queuePause = queuePause;
        this.refusedWaits = List.copyOf(refusedWaits);
        this.failedWait = failedWait;
        this.sources = sources.isEmpty() ? Set.of() : Set.copyOf(sources);
    }

    /** This server imports the site: the import runs here and the site is one of its sites (or it has all). */
    public boolean runsHere(CarSource source) {
        return enabled && (sources.isEmpty() || sources.contains(source));
    }

    /** "GUAZI, AUTOWINI" -> those sites; blanks ignored; an unknown name stops the start (a typo must not import all). */
    static Set<CarSource> parse(List<String> names) {
        Set<CarSource> out = EnumSet.noneOf(CarSource.class);
        for (String n : names) {
            if (n != null && !n.isBlank()) {
                out.add(CarSource.valueOf(n.trim().toUpperCase(Locale.ROOT)));
            }
        }
        return out;
    }
}
