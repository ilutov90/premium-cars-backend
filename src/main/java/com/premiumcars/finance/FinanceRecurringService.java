package com.premiumcars.finance;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.finance.FinanceDtos.Category;
import com.premiumcars.finance.FinanceDtos.Recurring;
import com.premiumcars.finance.FinanceDtos.RecurringRequest;
import com.premiumcars.finance.FinanceRecurringRepository.RecurringFields;
import com.premiumcars.finance.FinanceRecurringRepository.RecurringRow;

/**
 * Repeating income or expenses (optional; none by default): each makes one entry per date it falls on, by the daily
 * job ({@link FinanceRecurringJob}) and right after it is saved, the dates missed since its start or its last entry
 * included. An entry is made once per item and date (unique index), so a run twice changes nothing; an entry deleted
 * by hand is not made again (the item remembers its last date).
 */
@Service
public class FinanceRecurringService {

    private static final ZoneId SOFIA = ZoneId.of("Europe/Sofia");

    private final FinanceRecurringRepository recurring;
    private final FinanceCategoryRepository categories;
    private final FinanceEntryRepository entries;
    private final Clock clock;

    public FinanceRecurringService(FinanceRecurringRepository recurring, FinanceCategoryRepository categories,
                                   FinanceEntryRepository entries, Clock clock) {
        this.recurring = recurring;
        this.categories = categories;
        this.entries = entries;
        this.clock = clock;
    }

    public List<Recurring> list() {
        return recurring.findAll().stream().map(FinanceRecurringService::view).toList();
    }

    @Transactional
    public Recurring create(RecurringRequest r, String admin) {
        long id = recurring.insert(fields(r, null), admin);
        makeDue(row(id), today());
        return view(row(id));
    }

    @Transactional
    public Recurring update(long id, RecurringRequest r) {
        RecurringRow existing = row(id);
        recurring.update(id, fields(r, existing.categoryId()));
        makeDue(row(id), today());
        return view(row(id));
    }

    @Transactional
    public void delete(long id) {
        if (!recurring.delete(id)) {
            throw new NotFoundException("Repeating item not found: " + id);
        }
    }

    /** The active items that may have entries due by {@code today}. */
    public List<Long> activeIds(LocalDate today) {
        return recurring.findActiveStartedBy(today).stream().map(RecurringRow::id).toList();
    }

    /** One item's due entries, in one transaction (the job calls it once per item). */
    @Transactional
    public int makeDueOne(long id, LocalDate today) {
        return recurring.findById(id).map(r -> makeDue(r, today)).orElse(0);
    }

    private int makeDue(RecurringRow r, LocalDate today) {
        if (!r.active()) {
            return 0;
        }
        List<LocalDate> due = r.schedule().due(r.lastDate(), today);
        int made = 0;
        for (LocalDate d : due) {
            if (entries.insertRecurring(r.id(), r.kind(), r.categoryId(), d, r.amountEur(), r.description(),
                    r.createdBy())) {
                made++;
            }
        }
        if (!due.isEmpty()) {
            recurring.markMade(r.id(), due.getLast());
        }
        return made;
    }

    private RecurringFields fields(RecurringRequest r, Long currentCategoryId) {
        if (r == null || r.kind() == null) {
            throw new BadRequestException("Choose income or expense");
        }
        if (r.categoryId() == null) {
            throw new BadRequestException("Choose a category");
        }
        Category c = categories.findById(r.categoryId())
                .orElseThrow(() -> new BadRequestException("Category not found: " + r.categoryId()))
                .category();
        if (c.kind() != r.kind()) {
            throw new BadRequestException("The category is not of this kind");
        }
        if (c.archived() && !r.categoryId().equals(currentCategoryId)) {
            throw new BadRequestException("The category is archived");
        }
        var amount = FinanceService.amount(r.amountEur(), "amountEur");
        if (amount == null) {
            throw new BadRequestException("Enter the amount in EUR");
        }
        String description = FinanceService.clean(r.description());
        if (description != null && description.length() > FinanceService.MAX_DESCRIPTION) {
            throw new BadRequestException("The description is longer than " + FinanceService.MAX_DESCRIPTION
                    + " characters");
        }
        if (r.frequency() == null) {
            throw new BadRequestException("Choose monthly or yearly");
        }
        if (r.dayOfMonth() == null || r.dayOfMonth() < 1 || r.dayOfMonth() > 28) {
            throw new BadRequestException("dayOfMonth must be 1..28");
        }
        Integer month = null;
        if (r.frequency() == RecurringFrequency.YEARLY) {
            if (r.month() == null || r.month() < 1 || r.month() > 12) {
                throw new BadRequestException("month must be 1..12 for a yearly item");
            }
            month = r.month();
        }
        if (r.startDate() == null) {
            throw new BadRequestException("Enter the start date");
        }
        if (r.endDate() != null && r.endDate().isBefore(r.startDate())) {
            throw new BadRequestException("The end date must not be before the start date");
        }
        return new RecurringFields(r.kind(), r.categoryId(), amount, description, r.frequency(), r.dayOfMonth(),
                month, r.startDate(), r.endDate(), r.active() == null || r.active());
    }

    private RecurringRow row(long id) {
        return recurring.findById(id).orElseThrow(() -> new NotFoundException("Repeating item not found: " + id));
    }

    /** Today in Sofia. */
    public LocalDate today() {
        return LocalDate.now(clock.withZone(SOFIA));
    }

    static Recurring view(RecurringRow r) {
        LocalDate next = r.active() ? r.schedule().next(r.lastDate()) : null;
        return new Recurring(r.id(), r.kind(), r.categoryId(), r.amountEur(), r.description(), r.frequency(),
                r.dayOfMonth(), r.month(), r.startDate(), r.endDate(), r.active(), r.categoryName(), next);
    }
}
