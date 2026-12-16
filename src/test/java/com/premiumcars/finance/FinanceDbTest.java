package com.premiumcars.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.CarStatus;
import com.premiumcars.catalog.service.CarService;
import com.premiumcars.catalog.web.dto.CarDtos.AdminCar;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.ConflictException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.finance.FinanceDtos.Category;
import com.premiumcars.finance.FinanceDtos.CategoryRequest;
import com.premiumcars.finance.FinanceDtos.ChannelMetrics;
import com.premiumcars.finance.FinanceDtos.Entry;
import com.premiumcars.finance.FinanceDtos.EntryFile;
import com.premiumcars.finance.FinanceDtos.EntryPage;
import com.premiumcars.finance.FinanceDtos.EntryRequest;
import com.premiumcars.finance.FinanceDtos.OrderProfit;
import com.premiumcars.finance.FinanceDtos.Recurring;
import com.premiumcars.finance.FinanceDtos.RecurringRequest;
import com.premiumcars.finance.FinanceDtos.Summary;
import com.premiumcars.finance.FinanceEntryRepository.EntryFields;
import com.premiumcars.finance.FinanceEntryRepository.Filter;
import com.premiumcars.importing.ImportedCar;
import com.premiumcars.inquiry.Attribution;
import com.premiumcars.inquiry.InquiryDtos.InquiryRequest;
import com.premiumcars.inquiry.InquiryService;
import com.premiumcars.order.Customer;
import com.premiumcars.order.OrderDtos.OrderRequest;
import com.premiumcars.order.OrderService;
import com.premiumcars.order.OrderStatus;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class FinanceDbTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4};

    @Autowired
    FinanceService service;

    @Autowired
    FinanceFileService fileService;

    @Autowired
    FinanceRecurringService recurringService;

    @Autowired
    FinanceCategoryRepository categoryRepository;

    @Autowired
    FinanceEntryRepository entryRepository;

    @Autowired
    FinanceEntryFileRepository fileRepository;

    @Autowired
    FinanceRecurringRepository recurringRepository;

    @Autowired
    CarService carService;

    @Autowired
    OrderService orderService;

    @Autowired
    InquiryService inquiryService;

    @Autowired
    JdbcClient jdbc;

    private Category newCategory(FinanceKind kind, AdChannel channel) {
        return service.createCategory(new CategoryRequest(kind, "Test " + UUID.randomUUID(), channel, null, null));
    }

    private EntryRequest request(FinanceKind kind, Category category, LocalDate date, String amount,
                                 String description) {
        return new EntryRequest(kind, category.id(), date, new BigDecimal(amount), null, null, description, null);
    }

    private AdminCar newCar(String title) {
        String ref = "FN" + UUID.randomUUID().toString().substring(0, 8);
        AdminCar car = carService.createDraft(new ImportedCar(ref, null,
                CarSpecs.builder().title(title).make("Kia").model("K5").year(2022).mileageKm(31000).build(),
                new BigDecimal("15000"), "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/goods/detail?listingId=" + ref);
        carService.changeStatus(car.id(), CarStatus.PUBLISHED);
        return carService.getAdmin(car.id());
    }

    private long agreedOrder(AdminCar car, String customerName, LocalDate contract) {
        return orderService.create(new OrderRequest(car.id(),
                new Customer(customerName, "+359 888 123 456", null, null, null, null, null), null,
                new BigDecimal("21000.50"), null, OrderStatus.CONTRACT_SIGNED, null, contract, null, null, null),
                "admin").id();
    }

    @Test
    void testCategories_SeededRows_CarProfitIsIncomeAndFirst() {
        List<FinanceCategoryRepository.CategoryRow> all = categoryRepository.findAll();

        assertThat(all).extracting(r -> r.category().kind()).startsWith(FinanceKind.INCOME);
        FinanceCategoryRepository.CategoryRow profit = all.stream()
                .filter(r -> "CAR_PROFIT".equals(r.systemKey())).findFirst().orElseThrow();
        assertThat(profit.category().kind()).isEqualTo(FinanceKind.INCOME);
        assertThat(profit.category().name()).isEqualTo("Печалба от кола");
        assertThat(categoryRepository.carProfitId()).contains(profit.category().id());
        assertThat(all).extracting(r -> r.category().channel()).contains(AdChannel.FACEBOOK, AdChannel.GOOGLE);
        assertThat(service.categories()).hasSizeGreaterThanOrEqualTo(12);
        assertThat(categoryRepository.findById(profit.category().id())).isPresent();
        assertThat(categoryRepository.findById(-5)).isEmpty();
    }

    @Test
    void testCategories_CrudAndRules_EnforcedAgainstTheDatabase() {
        Category expense = newCategory(FinanceKind.EXPENSE, AdChannel.GOOGLE);
        assertThat(expense.channel()).isEqualTo(AdChannel.GOOGLE);
        assertThat(expense.used()).isFalse();

        assertThatThrownBy(() -> service.createCategory(new CategoryRequest(FinanceKind.EXPENSE,
                expense.name().toUpperCase(), null, null, null))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.createCategory(new CategoryRequest(FinanceKind.INCOME,
                "Income " + UUID.randomUUID(), AdChannel.FACEBOOK, null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThat(service.createCategory(new CategoryRequest(FinanceKind.INCOME, expense.name(), null, null, null))
                .kind()).isEqualTo(FinanceKind.INCOME);
        assertThat(categoryRepository.nameTaken(FinanceKind.EXPENSE, expense.name().toLowerCase(), null)).isTrue();
        assertThat(categoryRepository.nameTaken(FinanceKind.EXPENSE, expense.name(), expense.id())).isFalse();

        String renamed = "Renamed " + UUID.randomUUID();
        Category updated = service.updateCategory(expense.id(),
                new CategoryRequest(FinanceKind.EXPENSE, renamed, null, 7, true));
        assertThat(updated.name()).isEqualTo(renamed);
        assertThat(updated.channel()).isNull();
        assertThat(updated.sortOrder()).isEqualTo(7);
        assertThat(updated.archived()).isTrue();

        Category kindChange = service.updateCategory(expense.id(),
                new CategoryRequest(FinanceKind.INCOME, renamed, null, 7, false));
        assertThat(kindChange.kind()).isEqualTo(FinanceKind.INCOME);

        Category used = newCategory(FinanceKind.EXPENSE, null);
        service.createEntry(request(FinanceKind.EXPENSE, used, LocalDate.of(2030, 1, 5), "10", "used"), "admin");
        assertThat(service.categories().stream().filter(c -> c.id() == used.id()).findFirst().orElseThrow().used())
                .isTrue();
        assertThatThrownBy(() -> service.updateCategory(used.id(),
                new CategoryRequest(FinanceKind.INCOME, used.name(), null, null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.deleteCategory(used.id())).isInstanceOf(BadRequestException.class);

        long profitId = categoryRepository.carProfitId().orElseThrow();
        Category profit = service.categories().stream().filter(c -> c.id() == profitId).findFirst().orElseThrow();
        assertThatThrownBy(() -> service.deleteCategory(profitId)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.updateCategory(profitId,
                new CategoryRequest(FinanceKind.EXPENSE, profit.name(), null, null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThat(service.updateCategory(profitId,
                new CategoryRequest(FinanceKind.INCOME, "Renamed profit", null, 0, false)).name())
                .isEqualTo("Renamed profit");
        service.updateCategory(profitId, new CategoryRequest(FinanceKind.INCOME, profit.name(), null, 0, false));

        service.deleteCategory(expense.id());
        assertThatThrownBy(() -> service.deleteCategory(expense.id())).isInstanceOf(NotFoundException.class);
        assertThat(categoryRepository.delete(expense.id())).isFalse();
    }

    @Test
    void testEntries_CreateUpdateDeleteAndEveryFilter_ListsAndTotalsMatch() {
        Category income = newCategory(FinanceKind.INCOME, null);
        Category adsCategory = newCategory(FinanceKind.EXPENSE, AdChannel.FACEBOOK);
        Category server = newCategory(FinanceKind.EXPENSE, null);
        LocalDate d1 = LocalDate.of(2031, 1, 10);
        LocalDate d2 = LocalDate.of(2031, 2, 15);
        LocalDate d3 = LocalDate.of(2031, 3, 20);

        Entry ads = service.createEntry(new EntryRequest(FinanceKind.EXPENSE, adsCategory.id(), d1,
                new BigDecimal("100"), new BigDecimal("120"), "USD", "  Alpha ads  ", null), "admin");
        Entry srv = service.createEntry(request(FinanceKind.EXPENSE, server, d2, "50.255", "Beta VM"), "admin");
        Entry car = service.createEntry(request(FinanceKind.INCOME, income, d3, "1000", "Gamma sale"), "admin");

        assertThat(ads.description()).isEqualTo("Alpha ads");
        assertThat(ads.originalCurrency()).isEqualTo("USD");
        assertThat(ads.originalAmount()).isEqualByComparingTo("120");
        assertThat(ads.categoryName()).isEqualTo(adsCategory.name());
        assertThat(ads.createdBy()).isEqualTo("admin");
        assertThat(ads.createdAt()).isNotNull();
        assertThat(srv.amountEur()).isEqualByComparingTo("50.26");
        assertThat(entryRepository.findById(car.id())).isPresent();
        assertThat(entryRepository.findById(-1)).isEmpty();

        EntryPage all = service.entries(LocalDate.of(2031, 1, 1), LocalDate.of(2031, 12, 31), null, null, null, 0,
                50);
        assertThat(all.items()).extracting(Entry::id).containsExactly(car.id(), srv.id(), ads.id());
        assertThat(all.totalItems()).isEqualTo(3);
        assertThat(all.totalPages()).isEqualTo(1);
        assertThat(all.incomeEur()).isEqualByComparingTo("1000.00");
        assertThat(all.expenseEur()).isEqualByComparingTo("150.26");
        assertThat(all.netEur()).isEqualByComparingTo("849.74");

        EntryPage paged = service.entries(LocalDate.of(2031, 1, 1), LocalDate.of(2031, 12, 31), null, null, null, 1,
                2);
        assertThat(paged.items()).extracting(Entry::id).containsExactly(ads.id());
        assertThat(paged.totalPages()).isEqualTo(2);
        assertThat(paged.expenseEur()).isEqualByComparingTo("150.26");

        EntryPage fromTo = service.entries(d2, d2, null, null, null, 0, 50);
        assertThat(fromTo.items()).extracting(Entry::id).containsExactly(srv.id());
        assertThat(service.entries(d2, null, null, null, null, 0, 200).items())
                .extracting(Entry::id).contains(srv.id(), car.id()).doesNotContain(ads.id());
        assertThat(service.entries(null, d1, null, null, null, 0, 200).items())
                .extracting(Entry::id).contains(ads.id()).doesNotContain(srv.id(), car.id());

        EntryPage incomes = service.entries(d1, d3, FinanceKind.INCOME, null, null, 0, 50);
        assertThat(incomes.items()).extracting(Entry::id).containsExactly(car.id());
        assertThat(incomes.expenseEur()).isEqualByComparingTo("0");
        EntryPage expenses = service.entries(d1, d3, FinanceKind.EXPENSE, null, null, 0, 50);
        assertThat(expenses.items()).extracting(Entry::id).containsExactly(srv.id(), ads.id());
        assertThat(expenses.incomeEur()).isEqualByComparingTo("0");

        EntryPage byCategory = service.entries(null, null, null, server.id(), null, 0, 50);
        assertThat(byCategory.items()).extracting(Entry::id).containsExactly(srv.id());
        assertThat(byCategory.netEur()).isEqualByComparingTo("-50.26");

        assertThat(service.entries(d1, d3, null, null, "BETA", 0, 50).items())
                .extracting(Entry::id).containsExactly(srv.id());
        assertThat(service.entries(d1, d3, null, null, "  alpha ", 0, 50).items())
                .extracting(Entry::id).containsExactly(ads.id());
        assertThat(service.entries(d1, d3, null, null, "%", 0, 50).items()).isEmpty();
        assertThat(service.entries(d1, d3, null, null, "_", 0, 50).items()).isEmpty();
        assertThat(service.entries(d1, d3, FinanceKind.EXPENSE, adsCategory.id(), "ads", 0, 50).items())
                .extracting(Entry::id).containsExactly(ads.id());
        assertThat(entryRepository.count(new Filter(d1, d3, null, null, null))).isEqualTo(3);
        assertThat(entryRepository.totals(new Filter(d1, d3, FinanceKind.EXPENSE, null, "vm")).expenseEur())
                .isEqualByComparingTo("50.26");

        assertThatThrownBy(() -> service.entries(d3, d1, null, null, null, 0, 50))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.entries(null, null, null, null, null, -1, 50))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.entries(null, null, null, null, null, 0, 0))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.entries(null, null, null, null, null, 0, 201))
                .isInstanceOf(BadRequestException.class);

        Entry updated = service.updateEntry(srv.id(), new EntryRequest(FinanceKind.EXPENSE, server.id(), d1,
                new BigDecimal("75"), null, null, null, null));
        assertThat(updated.amountEur()).isEqualByComparingTo("75.00");
        assertThat(updated.date()).isEqualTo(d1);
        assertThat(updated.description()).isNull();
        assertThat(updated.originalAmount()).isNull();
        assertThat(service.entries(d1, d3, null, null, null, 0, 50).items())
                .extracting(Entry::id).containsExactly(car.id(), srv.id(), ads.id());

        assertThatThrownBy(() -> service.updateEntry(srv.id(), request(FinanceKind.INCOME, server, d1, "5", null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.updateEntry(srv.id(),
                new EntryRequest(FinanceKind.EXPENSE, server.id(), d1, new BigDecimal("5"), new BigDecimal("5"),
                        null, null, null))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.updateEntry(srv.id(),
                new EntryRequest(FinanceKind.EXPENSE, server.id(), d1, new BigDecimal("5"), new BigDecimal("5"),
                        "usd", null, null))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.updateEntry(srv.id(), request(FinanceKind.EXPENSE, server, d1, "0", null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.updateEntry(-1, request(FinanceKind.EXPENSE, server, d1, "5", null)))
                .isInstanceOf(NotFoundException.class);

        service.updateCategory(server.id(), new CategoryRequest(FinanceKind.EXPENSE, server.name(), null, 0, true));
        assertThatThrownBy(() -> service.createEntry(request(FinanceKind.EXPENSE, server, d1, "5", null), "admin"))
                .isInstanceOf(BadRequestException.class);
        assertThat(service.updateEntry(srv.id(), request(FinanceKind.EXPENSE, server, d1, "80", null)).amountEur())
                .isEqualByComparingTo("80");

        fileService.deleteEntry(srv.id());
        assertThatThrownBy(() -> service.entry(srv.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fileService.deleteEntry(srv.id())).isInstanceOf(NotFoundException.class);
        assertThat(entryRepository.delete(car.id())).isTrue();
        assertThat(entryRepository.delete(car.id())).isFalse();
        assertThat(service.entries(d1, d3, null, null, null, 0, 50).items())
                .extracting(Entry::id).containsExactly(ads.id());
    }

    @Test
    void testOrderProfits_MissingAndPresent_ListedWithSuggestedProfit() {
        long profitCategory = categoryRepository.carProfitId().orElseThrow();
        LocalDate contract = LocalDate.of(2034, 5, 4);
        AdminCar carA = newCar("Finance Order Car A");
        AdminCar carB = newCar("Finance Order Car B");
        jdbc.sql("UPDATE car SET price_breakdown = CAST(:b AS jsonb) WHERE id = :id")
                .param("b", "{\"profitEur\": 1200}").param("id", carA.id()).update();
        long orderA = agreedOrder(carA, "Finance Buyer Aaa", contract);
        long orderB = agreedOrder(carB, "Finance Buyer Bbb", contract.plusDays(1));
        long lead = orderService.create(new OrderRequest(null,
                new Customer("Finance Lead", "0899 222 333", null, null, null, null, null), null, null, null,
                OrderStatus.LEAD, null, null, null, null, null), "admin").id();

        assertThat(service.orderProfits(true)).extracting(OrderProfit::orderId)
                .contains(orderA, orderB).doesNotContain(lead);
        assertThat(entryRepository.orderExists(orderA)).isTrue();
        assertThat(entryRepository.orderExists(-1)).isFalse();
        assertThat(entryRepository.findIdByOrder(orderA)).isEmpty();

        BigDecimal sitePrice = jdbc.sql("SELECT car_price_eur FROM customer_order WHERE id = :id")
                .param("id", orderA).query(BigDecimal.class).single();
        OrderProfit single = service.orderProfit(orderA);
        assertThat(single.orderTitle()).isEqualTo("Finance Order Car A");
        assertThat(single.customerName()).isEqualTo("Finance Buyer Aaa");
        assertThat(single.status()).isEqualTo(OrderStatus.CONTRACT_SIGNED);
        assertThat(single.contractDate()).isEqualTo(contract);
        assertThat(single.agreedPriceEur()).isEqualByComparingTo("21000.50");
        assertThat(single.suggestedEur())
                .isEqualByComparingTo(new BigDecimal("1200").add(new BigDecimal("21000.50").subtract(sitePrice)));
        assertThat(single.carProfitCategoryId()).isEqualTo(profitCategory);
        assertThat(single.entryId()).isNull();
        assertThat(service.orderProfit(lead).status()).isEqualTo(OrderStatus.LEAD);
        assertThatThrownBy(() -> service.orderProfit(-1)).isInstanceOf(NotFoundException.class);

        Entry entry = service.createEntry(new EntryRequest(FinanceKind.INCOME, profitCategory, contract,
                new BigDecimal("1500"), null, null, "profit of A", orderA), "admin");
        assertThat(entry.orderId()).isEqualTo(orderA);
        assertThat(entry.orderTitle()).isEqualTo("Finance Order Car A");
        assertThat(entryRepository.findIdByOrder(orderA)).contains(entry.id());

        assertThatThrownBy(() -> service.createEntry(new EntryRequest(FinanceKind.INCOME, profitCategory, contract,
                new BigDecimal("1"), null, null, null, orderA), "admin")).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.createEntry(new EntryRequest(FinanceKind.INCOME, profitCategory, contract,
                new BigDecimal("1"), null, null, null, -1L), "admin")).isInstanceOf(BadRequestException.class);
        assertThat(service.updateEntry(entry.id(), new EntryRequest(FinanceKind.INCOME, profitCategory, contract,
                new BigDecimal("1600"), null, null, "profit of A", orderA)).amountEur())
                .isEqualByComparingTo("1600");
        Entry other = service.createEntry(new EntryRequest(FinanceKind.INCOME, profitCategory, contract,
                new BigDecimal("10"), null, null, null, null), "admin");
        assertThatThrownBy(() -> service.updateEntry(other.id(), new EntryRequest(FinanceKind.INCOME,
                profitCategory, contract, new BigDecimal("10"), null, null, null, orderA)))
                .isInstanceOf(ConflictException.class);

        assertThat(service.orderProfits(true)).extracting(OrderProfit::orderId)
                .contains(orderB).doesNotContain(orderA, lead);
        List<OrderProfit> everything = service.orderProfits(false);
        assertThat(everything).extracting(OrderProfit::orderId).contains(orderA, orderB).doesNotContain(lead);
        OrderProfit listed = everything.stream().filter(p -> p.orderId() == orderA).findFirst().orElseThrow();
        assertThat(listed.entryId()).isEqualTo(entry.id());
        assertThat(listed.entryAmountEur()).isEqualByComparingTo("1600");
        assertThat(everything.indexOf(everything.stream().filter(p -> p.orderId() == orderB).findFirst().orElseThrow()))
                .isLessThan(everything.indexOf(listed));

        assertThat(service.entries(null, null, null, null, "Finance Buyer Aaa", 0, 50).items())
                .extracting(Entry::id).containsExactly(entry.id());
        assertThat(service.entries(null, null, null, null, "finance order car a", 0, 50).items())
                .extracting(Entry::id).containsExactly(entry.id());

        orderService.delete(orderA);
        Entry orphan = service.entry(entry.id());
        assertThat(orphan.orderId()).isNull();
        assertThat(orphan.orderTitle()).isNull();
        orderService.delete(orderB);
        orderService.delete(lead);
    }

    @Test
    void testSummary_PeriodAndAllTime_EmptyMonthsFilledAndCategoriesBiggestFirst() {
        Category income = newCategory(FinanceKind.INCOME, null);
        Category big = newCategory(FinanceKind.EXPENSE, null);
        Category small = newCategory(FinanceKind.EXPENSE, null);
        LocalDate from = LocalDate.of(2032, 1, 1);
        LocalDate to = LocalDate.of(2032, 5, 31);
        FinanceDtos.Totals before = service.summary(from, to).allTime();
        service.createEntry(request(FinanceKind.INCOME, income, LocalDate.of(2032, 1, 31), "900", null), "admin");
        service.createEntry(request(FinanceKind.EXPENSE, big, LocalDate.of(2032, 1, 31), "300", null), "admin");
        service.createEntry(request(FinanceKind.EXPENSE, small, LocalDate.of(2032, 4, 1), "20.50", null), "admin");
        service.createEntry(request(FinanceKind.EXPENSE, small, LocalDate.of(2032, 6, 1), "7", null), "admin");

        Summary s = service.summary(from, to);

        assertThat(s.period().incomeEur()).isEqualByComparingTo("900");
        assertThat(s.period().expenseEur()).isEqualByComparingTo("320.50");
        assertThat(s.period().netEur()).isEqualByComparingTo("579.50");
        assertThat(s.allTime().expenseEur().subtract(before.expenseEur())).isEqualByComparingTo("327.50");
        assertThat(s.allTime().incomeEur().subtract(before.incomeEur())).isEqualByComparingTo("900");
        assertThat(s.carProfitCategoryId()).isEqualTo(categoryRepository.carProfitId().orElseThrow());
        assertThat(s.byCategory()).extracting(FinanceDtos.CategoryTotal::name)
                .containsExactly(income.name(), big.name(), small.name());
        assertThat(s.byCategory().get(2).amountEur()).isEqualByComparingTo("20.50");
        assertThat(s.byMonth()).extracting(FinanceDtos.MonthTotal::month)
                .containsExactly("2032-01", "2032-02", "2032-03", "2032-04", "2032-05");
        assertThat(s.byMonth().get(0).incomeEur()).isEqualByComparingTo("900");
        assertThat(s.byMonth().get(0).expenseEur()).isEqualByComparingTo("300");
        assertThat(s.byMonth().get(0).netEur()).isEqualByComparingTo("600");
        assertThat(s.byMonth().get(1).netEur()).isEqualByComparingTo("0");
        assertThat(s.byMonth().get(2).incomeEur()).isEqualByComparingTo("0");
        assertThat(s.byMonth().get(3).expenseEur()).isEqualByComparingTo("20.50");
        assertThat(s.byMonth().get(4).expenseEur()).isEqualByComparingTo("0");
        assertThat(s.channels()).extracting(ChannelMetrics::channel).containsExactly(AdChannel.values());

        assertThat(entryRepository.byCategory(from, to)).hasSize(3);
        assertThat(entryRepository.byMonth(from, to)).containsOnlyKeys("2032-01", "2032-04");
        assertThat(entryRepository.totalsBetween(from, to).netEur()).isEqualByComparingTo("579.50");
        assertThat(entryRepository.totalsBetween(null, null).incomeEur())
                .isGreaterThanOrEqualTo(new BigDecimal("900"));

        assertThatThrownBy(() -> service.summary(null, to)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.summary(to, from)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.summary(LocalDate.of(2000, 1, 1), LocalDate.of(2030, 1, 1)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testSummary_AdSpendAndInquiriesFromUtmSource_ChannelMetricsCalculated() {
        LocalDate today = recurringService.today();
        LocalDate from = today.minusDays(1);
        LocalDate to = today.plusDays(1);
        Summary before = service.summary(from, to);
        long facebookCategory = categoryRepository.findAll().stream()
                .filter(r -> r.category().channel() == AdChannel.FACEBOOK).findFirst().orElseThrow()
                .category().id();
        long googleCategory = categoryRepository.findAll().stream()
                .filter(r -> r.category().channel() == AdChannel.GOOGLE).findFirst().orElseThrow()
                .category().id();
        service.createEntry(new EntryRequest(FinanceKind.EXPENSE, facebookCategory, today, new BigDecimal("40"),
                null, null, null, null), "admin");
        service.createEntry(new EntryRequest(FinanceKind.EXPENSE, googleCategory, today, new BigDecimal("10"),
                null, null, null, null), "admin");

        AdminCar car = newCar("Finance Channel Car");
        var agreedInquiry = inquiryService.create(new InquiryRequest("Fb Buyer", "0888 400 001", null, "Hi",
                car.id(), null, true, null, new Attribution("fb", "paid", null, null, null, null)));
        inquiryService.create(new InquiryRequest("Fb Two", "0888 400 002", null, "Hi", null, null, true, null,
                new Attribution("Facebook", null, null, null, null, null)));
        inquiryService.create(new InquiryRequest("Google One", "0888 400 003", null, "Hi", null, null, true, null,
                new Attribution("google", "cpc", null, null, null, null)));
        inquiryService.create(new InquiryRequest("Organic", "0888 400 004", null, "Hi", null, null, true, null,
                new Attribution("newsletter", null, null, null, null, null)));
        var lead = inquiryService.order(agreedInquiry.id(), "admin");
        orderService.chooseCandidate(lead.id(), lead.candidates().get(0).id(), null);

        Summary after = service.summary(from, to);
        ChannelMetrics fbBefore = channel(before, AdChannel.FACEBOOK);
        ChannelMetrics fb = channel(after, AdChannel.FACEBOOK);
        ChannelMetrics gBefore = channel(before, AdChannel.GOOGLE);
        ChannelMetrics g = channel(after, AdChannel.GOOGLE);

        assertThat(fb.spendEur().subtract(fbBefore.spendEur())).isEqualByComparingTo("40");
        assertThat(fb.inquiries() - fbBefore.inquiries()).isEqualTo(2);
        assertThat(fb.orders() - fbBefore.orders()).isEqualTo(1);
        assertThat(g.spendEur().subtract(gBefore.spendEur())).isEqualByComparingTo("10");
        assertThat(g.inquiries() - gBefore.inquiries()).isEqualTo(1);
        assertThat(g.orders() - gBefore.orders()).isZero();
        assertThat(fb.costPerInquiryEur()).isEqualByComparingTo(
                FinanceService.costPer(fb.spendEur(), fb.inquiries()));
        assertThat(fb.costPerOrderEur()).isEqualByComparingTo(FinanceService.costPer(fb.spendEur(), fb.orders()));
        assertThat(entryRepository.spendByChannel(from, to).get(AdChannel.FACEBOOK))
                .isGreaterThanOrEqualTo(new BigDecimal("40"));
    }

    private static ChannelMetrics channel(Summary s, AdChannel channel) {
        return s.channels().stream().filter(c -> c.channel() == channel).findFirst().orElseThrow();
    }

    @Test
    void testCsv_EntriesOfAPeriod_OldestFirstWithHeaderAndBom() {
        Category income = newCategory(FinanceKind.INCOME, null);
        Category expense = newCategory(FinanceKind.EXPENSE, null);
        service.createEntry(request(FinanceKind.INCOME, income, LocalDate.of(2033, 3, 1), "1000.5", "Later"),
                "admin");
        service.createEntry(new EntryRequest(FinanceKind.EXPENSE, expense.id(), LocalDate.of(2033, 2, 1),
                new BigDecimal("12.30"), new BigDecimal("14"), "USD", "Earlier; \"quoted\"", null), "admin");

        String csv = new String(service.csv(LocalDate.of(2033, 1, 1), LocalDate.of(2033, 12, 31)),
                StandardCharsets.UTF_8);

        assertThat(csv).startsWith("﻿" + FinanceCsv.HEADER);
        String[] lines = csv.split("\r\n");
        assertThat(lines).hasSize(3);
        assertThat(lines[1]).startsWith("2033-02-01;Разход;" + expense.name() + ";12,30;14,00;USD;");
        assertThat(lines[2]).startsWith("2033-03-01;Приход;" + income.name() + ";1000,50;");
        assertThat(entryRepository.findAllOldestFirst(new Filter(LocalDate.of(2033, 1, 1), null, null, null, null))
                .stream().map(Entry::date).toList()).isSorted();
        assertThatThrownBy(() -> service.csv(LocalDate.of(2034, 1, 1), LocalDate.of(2033, 1, 1)))
                .isInstanceOf(BadRequestException.class);
        assertThat(new String(service.csv(null, null), StandardCharsets.UTF_8)).contains(income.name());
    }

    @Test
    void testRecurring_MonthlyCreatedThenRunAgain_CatchesUpOnceAndIsIdempotent() {
        Category category = newCategory(FinanceKind.EXPENSE, null);
        LocalDate today = recurringService.today();
        LocalDate start = today.minusMonths(3).withDayOfMonth(1);

        Recurring created = recurringService.create(new RecurringRequest(FinanceKind.EXPENSE, category.id(),
                new BigDecimal("30"), " Server ", RecurringFrequency.MONTHLY, 1, null, start, null, null),
                "admin");

        assertThat(created.active()).isTrue();
        assertThat(created.categoryName()).isEqualTo(category.name());
        assertThat(created.description()).isEqualTo("Server");
        assertThat(created.nextDate()).isEqualTo(today.withDayOfMonth(1).plusMonths(1));
        List<Entry> made = service.entries(null, null, null, category.id(), null, 0, 50).items();
        assertThat(made).hasSize(4);
        assertThat(made).extracting(Entry::recurringId).containsOnly(created.id());
        assertThat(made).extracting(Entry::date).containsExactly(today.withDayOfMonth(1),
                today.minusMonths(1).withDayOfMonth(1), today.minusMonths(2).withDayOfMonth(1), start);
        assertThat(made).extracting(Entry::createdBy).containsOnly("admin");
        assertThat(recurringRepository.findById(created.id()).orElseThrow().lastDate())
                .isEqualTo(today.withDayOfMonth(1));

        assertThat(recurringService.activeIds(today)).contains(created.id());
        assertThat(recurringService.makeDueOne(created.id(), today)).isZero();
        assertThat(recurringService.makeDueOne(-1, today)).isZero();
        assertThat(service.entries(null, null, null, category.id(), null, 0, 50).totalItems()).isEqualTo(4);
        assertThat(recurringService.makeDueOne(created.id(), today.plusMonths(2))).isEqualTo(2);
        assertThat(service.entries(null, null, null, category.id(), null, 0, 50).totalItems()).isEqualTo(6);

        assertThat(entryRepository.insertRecurring(created.id(), FinanceKind.EXPENSE, category.id(), start,
                new BigDecimal("30"), null, "admin")).isFalse();
        assertThat(entryRepository.insertRecurring(created.id(), FinanceKind.EXPENSE, category.id(),
                start.plusDays(1), new BigDecimal("30"), null, "admin")).isTrue();
        recurringRepository.markMade(created.id(), start);
        assertThat(recurringRepository.findById(created.id()).orElseThrow().lastDate())
                .isEqualTo(today.plusMonths(2).withDayOfMonth(1));

        assertThat(recurringService.list()).extracting(Recurring::id).contains(created.id());
        assertThat(categoryRepository.findById(category.id()).orElseThrow().category().used()).isTrue();
        assertThatThrownBy(() -> service.deleteCategory(category.id())).isInstanceOf(BadRequestException.class);
    }

    @Test
    void testRecurring_UpdateDeactivateAndDelete_EntriesStayWithoutTheLink() {
        Category category = newCategory(FinanceKind.EXPENSE, null);
        LocalDate today = recurringService.today();
        Recurring yearly = recurringService.create(new RecurringRequest(FinanceKind.EXPENSE, category.id(),
                new BigDecimal("15"), "Domain", RecurringFrequency.YEARLY, 5, 7, today.minusYears(2).withMonth(1)
                .withDayOfMonth(1), null, true), "admin");
        long madeSoFar = service.entries(null, null, null, category.id(), null, 0, 50).totalItems();
        assertThat(madeSoFar).isBetween(2L, 3L);
        assertThat(service.entries(null, null, null, category.id(), null, 0, 50).items())
                .allSatisfy(e -> assertThat(e.date().getMonthValue()).isEqualTo(7));

        Recurring updated = recurringService.update(yearly.id(), new RecurringRequest(FinanceKind.EXPENSE,
                category.id(), new BigDecimal("18"), "Domain", RecurringFrequency.YEARLY, 5, 7,
                yearly.startDate(), null, false));
        assertThat(updated.active()).isFalse();
        assertThat(updated.nextDate()).isNull();
        assertThat(updated.amountEur()).isEqualByComparingTo("18");
        assertThat(recurringService.activeIds(today)).doesNotContain(yearly.id());
        assertThat(recurringService.makeDueOne(yearly.id(), today.plusYears(5))).isZero();

        assertThatThrownBy(() -> recurringService.create(new RecurringRequest(FinanceKind.EXPENSE, category.id(),
                new BigDecimal("1"), null, RecurringFrequency.MONTHLY, 29, null, today, null, null), "admin"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> recurringService.create(new RecurringRequest(FinanceKind.EXPENSE, category.id(),
                new BigDecimal("1"), null, RecurringFrequency.YEARLY, 1, null, today, null, null), "admin"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> recurringService.update(-1, new RecurringRequest(FinanceKind.EXPENSE,
                category.id(), new BigDecimal("1"), null, RecurringFrequency.MONTHLY, 1, null, today, null, null)))
                .isInstanceOf(NotFoundException.class);

        Recurring future = recurringService.create(new RecurringRequest(FinanceKind.EXPENSE, category.id(),
                new BigDecimal("2"), null, RecurringFrequency.MONTHLY, 1, null, today.plusMonths(2), null, null),
                "admin");
        assertThat(recurringService.activeIds(today)).doesNotContain(future.id());
        assertThat(service.entries(null, null, null, category.id(), null, 0, 50).totalItems()).isEqualTo(madeSoFar);

        recurringService.delete(yearly.id());
        assertThatThrownBy(() -> recurringService.delete(yearly.id())).isInstanceOf(NotFoundException.class);
        assertThat(recurringRepository.delete(future.id())).isTrue();
        assertThat(recurringRepository.findAll()).extracting(r -> r.id()).doesNotContain(yearly.id(), future.id());
        List<Entry> remaining = service.entries(null, null, null, category.id(), null, 0, 50).items();
        assertThat(remaining).hasSize((int) madeSoFar);
        assertThat(remaining).extracting(Entry::recurringId).containsOnlyNulls();
    }

    @Test
    void testFiles_UploadReadAndDelete_StoredWithTheEntry() {
        Category expense = newCategory(FinanceKind.EXPENSE, null);
        Entry entry = service.createEntry(request(FinanceKind.EXPENSE, expense, LocalDate.of(2035, 1, 1), "9",
                null), "admin");

        EntryFile uploaded = fileService.upload(entry.id(), "..\\invoice.PNG", PNG, "admin");

        assertThat(uploaded.fileName()).isEqualTo("invoice.png");
        assertThat(uploaded.contentType()).isEqualTo("image/png");
        assertThat(uploaded.size()).isEqualTo(PNG.length);
        assertThat(service.entry(entry.id()).files()).extracting(EntryFile::id).containsExactly(uploaded.id());
        assertThat(fileRepository.findByEntry(entry.id())).hasSize(1);
        assertThat(fileRepository.find(entry.id(), uploaded.id()).orElseThrow().storageKey())
                .startsWith("finance/" + entry.id() + "/");
        assertThat(fileRepository.find(entry.id() + 1000, uploaded.id())).isEmpty();
        assertThat(fileRepository.viewsByEntry(List.of())).isEmpty();
        assertThat(fileRepository.viewsByEntry(List.of(entry.id()))).containsOnlyKeys(entry.id());
        assertThat(service.entries(null, null, null, expense.id(), null, 0, 10).items().get(0).files()).hasSize(1);

        FinanceFileService.FileContent content = fileService.file(entry.id(), uploaded.id());
        assertThat(content.bytes()).isEqualTo(PNG);
        assertThat(content.contentType()).isEqualTo("image/png");

        EntryFile second = fileService.upload(entry.id(), null, PNG, "admin");
        assertThat(second.fileName()).isEqualTo("file-" + entry.id() + ".png");

        assertThatThrownBy(() -> fileService.upload(entry.id(), "x.txt", "plain text".getBytes(), "admin"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> fileService.upload(entry.id(), "x.png", new byte[0], "admin"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> fileService.upload(-1, "x.png", PNG, "admin"))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fileService.file(entry.id(), -1)).isInstanceOf(NotFoundException.class);

        fileService.deleteFile(entry.id(), uploaded.id());
        assertThat(fileRepository.findByEntry(entry.id())).hasSize(1);
        assertThatThrownBy(() -> fileService.deleteFile(entry.id(), uploaded.id()))
                .isInstanceOf(NotFoundException.class);
        assertThat(fileRepository.delete(entry.id(), second.id())).isTrue();

        fileService.upload(entry.id(), "again.png", PNG, "admin");
        fileService.deleteEntry(entry.id());
        assertThat(fileRepository.findByEntry(entry.id())).isEmpty();
        assertThat(entryRepository.findById(entry.id())).isEmpty();
    }

    @Test
    void testEntryFields_RepositoryInsertAndUpdate_StoredAsGiven() {
        Category income = newCategory(FinanceKind.INCOME, null);
        long id = entryRepository.insert(new EntryFields(FinanceKind.INCOME, income.id(), LocalDate.of(2036, 6, 1),
                new BigDecimal("5.00"), new BigDecimal("6.00"), "BGN", "direct", null), "tester");
        entryRepository.update(id, new EntryFields(FinanceKind.INCOME, income.id(), LocalDate.of(2036, 6, 2),
                new BigDecimal("7.00"), null, null, null, null));

        Entry e = entryRepository.findById(id).orElseThrow();

        assertThat(e.date()).isEqualTo(LocalDate.of(2036, 6, 2));
        assertThat(e.amountEur()).isEqualByComparingTo("7");
        assertThat(e.originalCurrency()).isNull();
        assertThat(e.createdBy()).isEqualTo("tester");
        assertThat(entryRepository.find(new Filter(null, null, null, income.id(), null), 10, 0)).hasSize(1);
    }
}
