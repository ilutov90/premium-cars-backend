package com.premiumcars.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.premiumcars.order.OrderStatus;

/** The "Приходи и разходи" API (admin only). Money in EUR with 2 decimals; dates are Sofia calendar days. */
public final class FinanceDtos {

    private FinanceDtos() {
    }

    /** @param used some entry or repeating item has this category (it can then only be archived, not deleted) */
    public record Category(long id, FinanceKind kind, String name, AdChannel channel, int sortOrder,
                           boolean archived, boolean used) {
    }

    /**
     * @param sortOrder null = 0
     * @param archived  null = false
     */
    public record CategoryRequest(FinanceKind kind, String name, AdChannel channel, Integer sortOrder,
                                  Boolean archived) {
    }

    /** @param orderId the agreed order whose car's profit this income is (one entry per order) */
    public record EntryRequest(FinanceKind kind, Long categoryId, LocalDate date, BigDecimal amountEur,
                               BigDecimal originalAmount, String originalCurrency, String description,
                               Long orderId) {
    }

    public record EntryFile(long id, String fileName, String contentType, long size) {
    }

    /**
     * @param orderTitle  the order's car title as kept in the order
     * @param recurringId the repeating item that made this entry (null when entered by hand)
     */
    public record Entry(long id, FinanceKind kind, long categoryId, String categoryName, LocalDate date,
                        BigDecimal amountEur, BigDecimal originalAmount, String originalCurrency, String description,
                        Long orderId, String orderTitle, Long recurringId, List<EntryFile> files, String createdBy,
                        Instant createdAt) {

        public Entry withFiles(List<EntryFile> list) {
            return new Entry(id, kind, categoryId, categoryName, date, amountEur, originalAmount, originalCurrency,
                    description, orderId, orderTitle, recurringId, list, createdBy, createdAt);
        }
    }

    /** A page of entries; the totals are of every entry the filter matches, not only this page. */
    public record EntryPage(List<Entry> items, int page, int size, long totalItems, int totalPages,
                            BigDecimal incomeEur, BigDecimal expenseEur, BigDecimal netEur) {
    }

    /** @param netEur income minus expenses: positive = on the plus side */
    public record Totals(BigDecimal incomeEur, BigDecimal expenseEur, BigDecimal netEur) {

        public static Totals of(BigDecimal income, BigDecimal expense) {
            BigDecimal in = money(income);
            BigDecimal out = money(expense);
            return new Totals(in, out, in.subtract(out));
        }
    }

    public record CategoryTotal(long categoryId, String name, FinanceKind kind, BigDecimal amountEur) {
    }

    /** @param month "yyyy-MM" */
    public record MonthTotal(String month, BigDecimal incomeEur, BigDecimal expenseEur, BigDecimal netEur) {
    }

    /**
     * One ad channel over the period: what was spent on it and what came from it.
     *
     * @param orders            its inquiries whose order was agreed
     * @param costPerInquiryEur null when there were no inquiries
     * @param costPerOrderEur   null when there were no orders
     */
    public record ChannelMetrics(AdChannel channel, BigDecimal spendEur, long inquiries, long orders,
                                 BigDecimal costPerInquiryEur, BigDecimal costPerOrderEur) {
    }

    /**
     * @param carProfitCategoryId the category of the cars' profit ("Печалба от кола")
     * @param period              the entries dated in [from, to]
     * @param allTime             every entry ever
     * @param byCategory          the period per category, biggest first
     * @param byMonth             each month of [from, to], empty months with 0
     */
    public record Summary(LocalDate from, LocalDate to, Long carProfitCategoryId, Totals period, Totals allTime,
                          List<CategoryTotal> byCategory, List<MonthTotal> byMonth, List<ChannelMetrics> channels) {
    }

    /**
     * An agreed order and the profit its car is expected to have brought.
     *
     * @param suggestedEur the car's markup in its kept price breakdown plus (agreed price - the site price kept in the
     *                     order), the parts that are known; null when neither is
     * @param entryId      the entry already made for this order, if any
     * @param entryAmountEur that entry's amount (null when there is none)
     * @param carProfitCategoryId the category of the cars' profit, for the entry to make
     */
    public record OrderProfit(long orderId, String orderTitle, String customerName, OrderStatus status,
                              LocalDate contractDate, BigDecimal agreedPriceEur, BigDecimal suggestedEur,
                              Long entryId, BigDecimal entryAmountEur, Long carProfitCategoryId) {
    }

    /**
     * @param dayOfMonth 1..28
     * @param month      1..12 for YEARLY; null for MONTHLY
     * @param active     null = true
     */
    public record RecurringRequest(FinanceKind kind, Long categoryId, BigDecimal amountEur, String description,
                                   RecurringFrequency frequency, Integer dayOfMonth, Integer month,
                                   LocalDate startDate, LocalDate endDate, Boolean active) {
    }

    /** @param nextDate the next entry it will make; null when inactive or ended */
    public record Recurring(long id, FinanceKind kind, long categoryId, BigDecimal amountEur, String description,
                            RecurringFrequency frequency, int dayOfMonth, Integer month, LocalDate startDate,
                            LocalDate endDate, boolean active, String categoryName, LocalDate nextDate) {
    }

    /** An amount with 2 decimals; null as 0. */
    static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
