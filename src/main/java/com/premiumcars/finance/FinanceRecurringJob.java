package com.premiumcars.finance;

import java.time.LocalDate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every morning (06:15 Sofia) makes the repeating items' entries that are due, the missed ones included; not where
 * background jobs are off (a laptop worker).
 */
@Component
public class FinanceRecurringJob {

    private static final Logger log = LoggerFactory.getLogger(FinanceRecurringJob.class);

    private final FinanceRecurringService service;
    private final boolean backgroundJobs;

    public FinanceRecurringJob(FinanceRecurringService service,
                               @Value("${app.background-jobs:true}") boolean backgroundJobs) {
        this.service = service;
        this.backgroundJobs = backgroundJobs;
    }

    @Scheduled(cron = "${app.finance.recurring-cron:0 15 6 * * *}", zone = "Europe/Sofia")
    public void daily() {
        if (!backgroundJobs) {
            return;
        }
        LocalDate today = service.today();
        int made = 0;
        for (long id : service.activeIds(today)) {
            try {
                made += service.makeDueOne(id, today);
            } catch (RuntimeException e) {
                log.warn("Repeating finance item {} could not make its entries: {}", id, e.toString());
            }
        }
        if (made > 0) {
            log.info("Repeating finance items: {} entries made", made);
        }
    }
}
