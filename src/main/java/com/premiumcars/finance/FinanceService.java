package com.premiumcars.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.ConflictException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.finance.FinanceCategoryRepository.CategoryRow;
import com.premiumcars.finance.FinanceDtos.Category;
import com.premiumcars.finance.FinanceDtos.CategoryRequest;
import com.premiumcars.finance.FinanceDtos.ChannelMetrics;
import com.premiumcars.finance.FinanceDtos.Entry;
import com.premiumcars.finance.FinanceDtos.EntryFile;
import com.premiumcars.finance.FinanceDtos.EntryPage;
import com.premiumcars.finance.FinanceDtos.EntryRequest;
import com.premiumcars.finance.FinanceDtos.MonthTotal;
import com.premiumcars.finance.FinanceDtos.OrderProfit;
import com.premiumcars.finance.FinanceDtos.Summary;
import com.premiumcars.finance.FinanceDtos.Totals;
import com.premiumcars.finance.FinanceEntryRepository.EntryFields;
import com.premiumcars.finance.FinanceEntryRepository.Filter;
import com.premiumcars.finance.FinanceEntryRepository.OrderProfitRow;
import com.premiumcars.inquiry.InquiryRepository;
import com.premiumcars.inquiry.InquiryRepository.ChannelCount;

/** "Приходи и разходи": categories, entries, the summary and the orders' car profit. */
@Service
public class FinanceService {

    static final int MAX_PAGE_SIZE = 200;
    static final int MAX_DESCRIPTION = 500;
    static final int MAX_CATEGORY_NAME = 100;
    /** Below NUMERIC(12, 2)'s limit. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");
    /** The summary's months are listed one by one: at most 20 years. */
    private static final int MAX_SUMMARY_MONTHS = 240;
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    private final FinanceCategoryRepository categories;
    private final FinanceEntryRepository entries;
    private final FinanceEntryFileRepository files;
    private final InquiryRepository inquiries;

    public FinanceService(FinanceCategoryRepository categories, FinanceEntryRepository entries,
                          FinanceEntryFileRepository files, InquiryRepository inquiries) {
        this.categories = categories;
        this.entries = entries;
        this.files = files;
        this.inquiries = inquiries;
    }

    // ---------------------------------------------------------------- categories

    public List<Category> categories() {
        return categories.findAll().stream().map(CategoryRow::category).toList();
    }

    @Transactional
    public Category createCategory(CategoryRequest r) {
        CategoryInput in = categoryInput(r, null);
        long id = categories.insert(in.kind(), in.name(), in.channel(), in.sortOrder(), in.archived());
        return categoryRow(id).category();
    }

    @Transactional
    public Category updateCategory(long id, CategoryRequest r) {
        CategoryRow existing = categoryRow(id);
        CategoryInput in = categoryInput(r, id);
        if (in.kind() != existing.category().kind()) {
            if (existing.category().used()) {
                throw new BadRequestException("The kind of a category that is used cannot change");
            }
            if (existing.systemKey() != null) {
                throw new BadRequestException("The kind of this category cannot change");
            }
        }
        categories.update(id, in.kind(), in.name(), in.channel(), in.sortOrder(), in.archived());
        return categoryRow(id).category();
    }

    @Transactional
    public void deleteCategory(long id) {
        CategoryRow existing = categoryRow(id);
        if (existing.systemKey() != null) {
            throw new BadRequestException("This category cannot be deleted; archive it instead");
        }
        if (existing.category().used()) {
            throw new BadRequestException("The category is used by entries or repeating items; archive it instead");
        }
        categories.delete(id);
    }

    private record CategoryInput(FinanceKind kind, String name, AdChannel channel, int sortOrder,
                                 boolean archived) {
    }

    private CategoryInput categoryInput(CategoryRequest r, Long id) {
        if (r == null || r.kind() == null) {
            throw new BadRequestException("Choose income or expense");
        }
        String name = clean(r.name());
        if (name == null) {
            throw new BadRequestException("Enter the category's name");
        }
        if (name.length() > MAX_CATEGORY_NAME) {
            throw new BadRequestException("The name is longer than " + MAX_CATEGORY_NAME + " characters");
        }
        if (r.channel() != null && r.kind() != FinanceKind.EXPENSE) {
            throw new BadRequestException("Only an expense category can be an ad channel");
        }
        if (categories.nameTaken(r.kind(), name, id)) {
            throw new BadRequestException("A category with this name already exists");
        }
        return new CategoryInput(r.kind(), name, r.channel(), r.sortOrder() == null ? 0 : r.sortOrder(),
                Boolean.TRUE.equals(r.archived()));
    }

    private CategoryRow categoryRow(long id) {
        return categories.findById(id).orElseThrow(() -> new NotFoundException("Category not found: " + id));
    }

    // ---------------------------------------------------------------- entries

    public EntryPage entries(LocalDate from, LocalDate to, FinanceKind kind, Long categoryId, String q, int page,
                             int size) {
        if (page < 0) {
            throw new BadRequestException("page must be 0 or more");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("size must be 1.." + MAX_PAGE_SIZE);
        }
        Filter f = filter(from, to, kind, categoryId, q);
        long total = entries.count(f);
        List<Entry> items = withFiles(entries.find(f, size, page * size));
        Totals totals = entries.totals(f);
        int totalPages = (int) ((total + size - 1) / size);
        return new EntryPage(items, page, size, total, totalPages, totals.incomeEur(), totals.expenseEur(),
                totals.netEur());
    }

    public Entry entry(long id) {
        Entry e = entries.findById(id).orElseThrow(() -> new NotFoundException("Entry not found: " + id));
        return withFiles(List.of(e)).getFirst();
    }

    @Transactional
    public Entry createEntry(EntryRequest r, String admin) {
        long id = entries.insert(entryFields(r, null, null), admin);
        return entry(id);
    }

    @Transactional
    public Entry updateEntry(long id, EntryRequest r) {
        Entry existing = entry(id);
        entries.update(id, entryFields(r, id, existing.categoryId()));
        return entry(id);
    }

    /** The entries as CSV, oldest first; {@code from} / {@code to} optional. */
    public byte[] csv(LocalDate from, LocalDate to) {
        return FinanceCsv.build(entries.findAllOldestFirst(filter(from, to, null, null, null)));
    }

    private Filter filter(LocalDate from, LocalDate to, FinanceKind kind, Long categoryId, String q) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("\"from\" must not be after \"to\"");
        }
        return new Filter(from, to, kind, categoryId, clean(q));
    }

    /**
     * Checks a request: amount above 0, the category of the entry's kind (an archived one only when the entry has it
     * already), both original fields or neither, the order existing and without another entry.
     */
    private EntryFields entryFields(EntryRequest r, Long entryId, Long currentCategoryId) {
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
        if (r.date() == null) {
            throw new BadRequestException("Enter the date");
        }
        BigDecimal amount = amount(r.amountEur(), "amountEur");
        if (amount == null) {
            throw new BadRequestException("Enter the amount in EUR");
        }
        BigDecimal original = amount(r.originalAmount(), "originalAmount");
        String currency = clean(r.originalCurrency());
        if ((original == null) != (currency == null)) {
            throw new BadRequestException("Enter both the original amount and its currency, or neither");
        }
        if (currency != null && !CURRENCY.matcher(currency).matches()) {
            throw new BadRequestException("The currency must be 3 capital letters (e.g. USD)");
        }
        String description = clean(r.description());
        if (description != null && description.length() > MAX_DESCRIPTION) {
            throw new BadRequestException("The description is longer than " + MAX_DESCRIPTION + " characters");
        }
        if (r.orderId() != null) {
            if (!entries.orderExists(r.orderId())) {
                throw new BadRequestException("Order not found: " + r.orderId());
            }
            entries.findIdByOrder(r.orderId()).filter(other -> !other.equals(entryId)).ifPresent(other -> {
                throw new ConflictException("Order " + r.orderId() + " already has entry " + other);
            });
        }
        return new EntryFields(r.kind(), r.categoryId(), r.date(), amount, original, currency, description,
                r.orderId());
    }

    /** Above 0, at most 2 decimals' worth (rounded half up); null stays null. */
    static BigDecimal amount(BigDecimal value, String field) {
        if (value == null) {
            return null;
        }
        BigDecimal v = value.setScale(2, RoundingMode.HALF_UP);
        if (v.signum() <= 0) {
            throw new BadRequestException(field + " must be more than 0");
        }
        if (v.compareTo(MAX_AMOUNT) > 0) {
            throw new BadRequestException(field + " is too large");
        }
        return v;
    }

    private List<Entry> withFiles(List<Entry> list) {
        Map<Long, List<EntryFile>> byEntry = files.viewsByEntry(list.stream().map(Entry::id).toList());
        return list.stream().map(e -> e.withFiles(byEntry.getOrDefault(e.id(), List.of()))).toList();
    }

    // ---------------------------------------------------------------- summary

    public Summary summary(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new BadRequestException("\"from\" and \"to\" are required");
        }
        if (from.isAfter(to)) {
            throw new BadRequestException("\"from\" must not be after \"to\"");
        }
        YearMonth first = YearMonth.from(from);
        YearMonth last = YearMonth.from(to);
        if (first.plusMonths(MAX_SUMMARY_MONTHS).isBefore(last)) {
            throw new BadRequestException("A summary covers at most " + MAX_SUMMARY_MONTHS + " months");
        }
        Map<String, Totals> months = entries.byMonth(from, to);
        List<MonthTotal> byMonth = new ArrayList<>();
        for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) {
            Totals t = months.getOrDefault(m.toString(), Totals.of(null, null));
            byMonth.add(new MonthTotal(m.toString(), t.incomeEur(), t.expenseEur(), t.netEur()));
        }
        return new Summary(from, to, categories.carProfitId().orElse(null), entries.totalsBetween(from, to),
                entries.totalsBetween(null, null), entries.byCategory(from, to), byMonth, channels(from, to));
    }

    /** Every ad channel, also one without spend or inquiries. */
    private List<ChannelMetrics> channels(LocalDate from, LocalDate to) {
        Map<AdChannel, BigDecimal> spend = entries.spendByChannel(from, to);
        List<ChannelCount> counts = inquiries.countByAdChannel(from, to);
        List<ChannelMetrics> list = new ArrayList<>();
        for (AdChannel channel : AdChannel.values()) {
            BigDecimal s = spend.getOrDefault(channel, FinanceDtos.money(null));
            ChannelCount c = counts.stream().filter(x -> channel.name().equals(x.channel())).findFirst()
                    .orElse(new ChannelCount(channel.name(), 0, 0));
            list.add(new ChannelMetrics(channel, s, c.inquiries(), c.agreed(), costPer(s, c.inquiries()),
                    costPer(s, c.agreed())));
        }
        return list;
    }

    static BigDecimal costPer(BigDecimal spend, long count) {
        return count == 0 ? null : spend.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    // ---------------------------------------------------------------- the orders' car profit

    public List<OrderProfit> orderProfits(boolean missing) {
        Long category = categories.carProfitId().orElse(null);
        return entries.orderProfits(missing).stream().map(row -> profit(row, category)).toList();
    }

    public OrderProfit orderProfit(long orderId) {
        OrderProfitRow row = entries.orderProfit(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found: " + orderId));
        return profit(row, categories.carProfitId().orElse(null));
    }

    private static OrderProfit profit(OrderProfitRow r, Long category) {
        return new OrderProfit(r.orderId(), r.orderTitle(), r.customerName(), r.status(), r.contractDate(),
                r.agreedPriceEur(), OrderProfits.suggested(r.markupEur(), r.agreedPriceEur(), r.sitePriceEur()),
                r.entryId(), r.entryAmountEur(), category);
    }

    /** Trimmed; blank as null. */
    static String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }
}
