package com.premiumcars.inquiry;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.premiumcars.inquiry.InquiryRepository.Unfilled;

/**
 * Fills, once in the background after startup, what the inquiries from before 053 asked about where 053 could not:
 * the general form's ones (and those whose car is gone), read from their message
 * ({@link InquiryCarFacts#fromMessage}). Nothing left: nothing happens. Off on a second server that shares the
 * database ({@code app.background-jobs=false}) and with {@code app.inquiry.backfill-facts=false} (tests).
 */
@Component
@ConditionalOnProperty(name = "app.inquiry.backfill-facts", havingValue = "true", matchIfMissing = true)
public class InquiryFactsBackfill {

    private static final Logger log = LoggerFactory.getLogger(InquiryFactsBackfill.class);
    static final int BATCH = 200;

    @Value("${app.background-jobs:true}")
    private boolean backgroundJobs = true;

    private final InquiryRepository repo;

    public InquiryFactsBackfill(InquiryRepository repo) {
        this.repo = repo;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!backgroundJobs) {
            return;
        }
        Thread.ofVirtual().name("inquiry-facts-backfill").start(this::run);
    }

    /** @return how many inquiries were filled */
    public int run() {
        int filled = 0;
        try {
            List<String> makes = repo.knownMakes();
            long after = 0;
            while (true) {
                List<Unfilled> batch = repo.unfilled(after, BATCH);
                for (Unfilled row : batch) {
                    after = row.id();
                    if (repo.fillFacts(row.id(), InquiryCarFacts.fromMessage(row.message(), makes))) {
                        filled++;
                    }
                }
                if (batch.size() < BATCH) {
                    break;
                }
            }
            if (filled > 0) {
                log.info("Filled what {} older inquiries asked about from their messages", filled);
            }
        } catch (RuntimeException e) {
            log.warn("Filling the older inquiries' facts stopped: {}", e.toString());
        }
        return filled;
    }
}
