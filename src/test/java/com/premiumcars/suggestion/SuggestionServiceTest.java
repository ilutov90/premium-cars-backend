package com.premiumcars.suggestion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.premiumcars.media.ImageStorage;
import com.premiumcars.suggestion.SuggestionDtos.Item;
import com.premiumcars.suggestion.SuggestionDtos.Suggestions;
import com.premiumcars.suggestion.SuggestionRepository.CarRow;
import com.premiumcars.suggestion.SuggestionRepository.ItemRow;
import com.premiumcars.suggestion.SuggestionRepository.NameCount;
import com.premiumcars.suggestion.SuggestionRepository.NewSuggestion;

@ExtendWith(MockitoExtension.class)
class SuggestionServiceTest {

    @Mock
    private SuggestionRepository repo;

    @Mock
    private ImageStorage storage;

    @Captor
    private ArgumentCaptor<List<NewSuggestion>> captor;

    private SuggestionService service;

    @BeforeEach
    void setUp() {
        service = new SuggestionService(repo, storage, false, false);
    }

    private static CarRow car(long id, String source, String make, String model, Integer year, Integer km,
                              String price) {
        return new CarRow(id, source, make, model, year, km, new BigDecimal(price), true, false, false, false);
    }

    private static CarRow autowini(long id, String model, int year, String price) {
        return car(id, "AUTOWINI", "Hyundai", model, year, 50_000, price);
    }

    private List<NewSuggestion> refreshWith(CarRow... cars) {
        when(repo.publishedCars(any())).thenReturn(List.of(cars));
        service.refresh();
        verify(repo).replaceAll(captor.capture(), any());
        return captor.getValue();
    }

    private static List<Long> ids(List<NewSuggestion> out) {
        return out.stream().map(NewSuggestion::carId).toList();
    }

    @Test
    void testRefresh_PostedCar_Excluded() {
        CarRow posted = new CarRow(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 1000, new BigDecimal("10000"),
                true, true, false, false);
        assertTrue(refreshWith(posted).isEmpty());
    }

    @Test
    void testRefresh_ScheduledCar_Excluded() {
        CarRow scheduled = new CarRow(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 1000, new BigDecimal("10000"),
                true, false, true, false);
        assertTrue(refreshWith(scheduled).isEmpty());
    }

    @Test
    void testRefresh_DismissedCar_Excluded() {
        CarRow dismissed = new CarRow(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 1000, new BigDecimal("10000"),
                true, false, false, true);
        assertTrue(refreshWith(dismissed).isEmpty());
    }

    @Test
    void testRefresh_CarWithoutImage_Excluded() {
        CarRow noImage = new CarRow(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 1000, new BigDecimal("10000"),
                false, false, false, false);
        assertTrue(refreshWith(noImage).isEmpty());
    }

    @Test
    void testRefresh_CarOver200000Km_Excluded() {
        assertTrue(refreshWith(car(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 200_001, "10000")).isEmpty());
    }

    @Test
    void testRefresh_CarAtExactly200000Km_Kept() {
        assertEquals(List.of(1L),
                ids(refreshWith(car(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 200_000, "10000"))));
    }

    @Test
    void testRefresh_CarWithUnknownKm_Kept() {
        assertEquals(List.of(1L),
                ids(refreshWith(car(1, "AUTOWINI", "Hyundai", "Tucson", 2020, null, "10000"))));
    }

    @Test
    void testRefresh_PostedCarInSet_StillCountsForAverage() {
        CarRow posted = new CarRow(1, "AUTOWINI", "Hyundai", "Tucson", 2020, 1000, new BigDecimal("20000"),
                true, true, false, false);
        List<NewSuggestion> out = refreshWith(posted, autowiniCheap());
        assertEquals(List.of(2L), ids(out));
        assertEquals(0, new BigDecimal("15000").compareTo(out.get(0).modelAvgPriceEur()));
    }

    private static CarRow autowiniCheap() {
        return autowini(2, "Tucson", 2020, "10000");
    }

    @Test
    void testRefresh_FourthCheapestOfModel_Excluded() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Tucson", 2020, "8000"),
                autowini(2, "Tucson", 2020, "9000"),
                autowini(3, "Tucson", 2020, "10000"),
                autowini(4, "Tucson", 2020, "10500"),
                autowini(5, "Tucson", 2020, "30000"));
        assertTrue(!ids(out).contains(4L));
        assertTrue(!ids(out).contains(5L));
    }

    @Test
    void testRefresh_CarsTwoYearsApart_NotComparedWithEachOther() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Tucson", 2020, "10000"),
                autowini(2, "Tucson", 2020, "20000"),
                autowini(3, "Tucson", 2018, "30000"));
        assertEquals(List.of(1L, 3L), ids(out).stream().sorted().toList());
        NewSuggestion old = out.stream().filter(s -> s.carId() == 3).findFirst().orElseThrow();
        assertNull(old.modelAvgPriceEur());
        NewSuggestion first = out.stream().filter(s -> s.carId() == 1).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("15000").compareTo(first.modelAvgPriceEur()));
    }

    @Test
    void testRefresh_CarsOneYearApart_ComparedWithEachOther() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Tucson", 2020, "10000"),
                autowini(2, "Tucson", 2021, "20000"));
        assertEquals(List.of(1L), ids(out));
        assertEquals(0, new BigDecimal("15000").compareTo(out.get(0).modelAvgPriceEur()));
    }

    @Test
    void testRefresh_PriceAtAverage_Excluded() {
        assertTrue(refreshWith(
                autowini(1, "Tucson", 2020, "10000"),
                autowini(2, "Tucson", 2020, "10000")).isEmpty());
    }

    @Test
    void testRefresh_PriceAboveAverage_Excluded() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Tucson", 2020, "10000"),
                autowini(2, "Tucson", 2020, "14000"));
        assertEquals(List.of(1L), ids(out));
    }

    @Test
    void testRefresh_PriceUnderHalfOfAverage_Excluded() {
        assertTrue(refreshWith(
                autowini(1, "Tucson", 2020, "3000"),
                autowini(2, "Tucson", 2020, "10000"),
                autowini(3, "Tucson", 2020, "10000")).isEmpty());
    }

    @Test
    void testRefresh_PriceExactlyHalfOfAverage_Kept() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Tucson", 2020, "4000"),
                autowini(2, "Tucson", 2020, "10000"),
                autowini(3, "Tucson", 2020, "10000"));
        assertEquals(List.of(1L), ids(out));
        assertEquals(0, new BigDecimal("50.0").compareTo(out.get(0).belowAvgPct()));
    }

    @Test
    void testRefresh_SingleCarAlone_KeptWithZeroBelowAverage() {
        List<NewSuggestion> out = refreshWith(autowini(1, "Tucson", 2020, "10000"));
        assertEquals(1, out.size());
        assertEquals(0, BigDecimal.ZERO.compareTo(out.get(0).belowAvgPct()));
        assertNull(out.get(0).modelAvgPriceEur());
        assertEquals(1, out.get(0).rank());
    }

    @Test
    void testRefresh_MoreThanTwoCarsOfOneModel_AtMostTwoKept() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Tucson", 2020, "8000"),
                autowini(2, "Tucson", 2020, "9000"),
                autowini(3, "Tucson", 2020, "10000"),
                autowini(4, "Tucson", 2020, "20000"));
        assertEquals(List.of(1L, 2L), ids(out));
        assertEquals(List.of(1, 2), out.stream().map(NewSuggestion::rank).toList());
    }

    @Test
    void testRefresh_ManyModelsOnOneSource_AtMost25Kept() {
        List<CarRow> cars = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            cars.add(autowini(i + 1, "Model" + i, 2020, String.valueOf(10000 + i)));
        }
        when(repo.publishedCars(any())).thenReturn(cars);
        service.refresh();
        verify(repo).replaceAll(captor.capture(), any());
        List<NewSuggestion> out = captor.getValue();
        assertEquals(25, out.size());
        assertEquals(25, out.get(24).rank());
        assertEquals(1, out.get(0).rank());
    }

    @Test
    void testRefresh_SpellingsOfModel_FoldedIntoOneSet() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Santa Fe", 2020, "10000"),
                autowini(2, "santa-fe", 2020, "20000"));
        assertEquals(List.of(1L), ids(out));
        assertEquals(0, new BigDecimal("15000").compareTo(out.get(0).modelAvgPriceEur()));
    }

    @Test
    void testRefresh_ThreeSpellingsOfModel_AtMostTwoKept() {
        List<NewSuggestion> out = refreshWith(
                autowini(1, "Santa Fe", 2020, "8000"),
                autowini(2, "santa-fe", 2020, "9000"),
                autowini(3, "SANTAFE", 2020, "10000"),
                autowini(4, "Santa  Fe", 2020, "20000"));
        assertEquals(2, out.size());
    }

    @Test
    void testRefresh_PriceDrop_ScoreMultipliedBy1Point2AndRankedFirst() {
        CarRow a = autowini(1, "Tucson", 2020, "10000");
        CarRow b = autowini(2, "Sonata", 2020, "10000");
        when(repo.priceDrops(any())).thenReturn(Map.of(2L, new BigDecimal("500")));
        List<NewSuggestion> out = refreshWith(a, b);
        assertEquals(List.of(2L, 1L), ids(out));
        assertEquals(1.2, out.get(0).score() / out.get(1).score(), 1e-9);
        assertEquals(0, new BigDecimal("500").compareTo(out.get(0).priceDropEur()));
        assertNull(out.get(1).priceDropEur());
    }

    @Test
    void testRefresh_ModelWithInquiries_RankedFirst() {
        CarRow a = autowini(1, "Tucson", 2020, "9000");
        CarRow b = autowini(2, "Sonata", 2020, "10000");
        when(repo.inquiries(any())).thenReturn(List.of(new NameCount("Hyundai", "Sonata", 5)));
        List<NewSuggestion> out = refreshWith(a, b);
        assertEquals(List.of(2L, 1L), ids(out));
        assertEquals(5, out.get(0).inquiries());
        assertEquals(0, out.get(1).inquiries());
        assertTrue(out.get(0).score() > out.get(1).score());
    }

    @Test
    void testRefresh_MakeOnlyInquiries_CountHalfForScore() {
        CarRow a = autowini(1, "Tucson", 2020, "10000");
        when(repo.inquiries(any())).thenReturn(List.of(new NameCount("Hyundai", null, 4)));
        List<NewSuggestion> out = refreshWith(a);
        assertEquals(4, out.get(0).inquiries());
        assertEquals(3 * Math.log1p(2.0) + 0.5, out.get(0).score(), 1e-9);
    }

    @Test
    void testRefresh_PostedAndRemovedDemand_RaisesScoreAndIsReported() {
        CarRow a = autowini(1, "Tucson", 2020, "10000");
        when(repo.posted(any())).thenReturn(List.of(new NameCount("hyundai", "tucson", 3)));
        when(repo.removed(any())).thenReturn(List.of(new NameCount("Hyundai", "Tucson", 7)));
        List<NewSuggestion> out = refreshWith(a);
        assertEquals(3, out.get(0).posted());
        assertEquals(7, out.get(0).removed());
        assertEquals(2 * Math.log1p(3) + Math.log1p(7) + 0.5, out.get(0).score(), 1e-9);
    }

    @Test
    void testRefresh_CarsOfTwoSources_RankedSeparatelyAndNotCompared() {
        CarRow a = autowini(1, "Tucson", 2020, "10000");
        CarRow g = car(2, "GUAZI", "Hyundai", "Tucson", 2020, 50_000, "30000");
        List<NewSuggestion> out = refreshWith(a, g);
        assertEquals(2, out.size());
        for (NewSuggestion s : out) {
            assertEquals(1, s.rank());
            assertNull(s.modelAvgPriceEur());
        }
        assertEquals(List.of("AUTOWINI", "GUAZI"),
                out.stream().map(NewSuggestion::source).sorted().toList());
    }

    @Test
    void testRefresh_CarWithoutMake_Excluded() {
        assertTrue(refreshWith(car(1, "AUTOWINI", null, "Tucson", 2020, 1000, "10000")).isEmpty());
    }

    @Test
    void testList_CoverRefs_MappedToPublicUrlOrSourceUrl() {
        when(storage.publicUrl("cars/1.jpg")).thenReturn("https://cdn.example/cars/1.jpg");
        when(repo.items(any())).thenReturn(List.of(
                item(1, "AUTOWINI", "s:cars/1.jpg", 1),
                item(2, "AUTOWINI", "u:https://src.example/2.jpg", 2),
                item(3, "GUAZI", null, 1)));
        when(repo.generatedAt()).thenReturn(Optional.of(Instant.parse("2026-12-01T07:30:00Z")));

        Suggestions result = service.list();

        assertEquals(Instant.parse("2026-12-01T07:30:00Z"), result.generatedAt());
        assertEquals(2, result.sources().size());
        List<Item> autowini = result.sources().get(0).items();
        assertEquals("AUTOWINI", result.sources().get(0).source());
        assertEquals("https://cdn.example/cars/1.jpg", autowini.get(0).coverUrl());
        assertEquals("https://src.example/2.jpg", autowini.get(1).coverUrl());
        assertNull(result.sources().get(1).items().get(0).coverUrl());
    }

    @Test
    void testList_NoItems_NoSourcesAndNullGeneratedAt() {
        when(repo.items(any())).thenReturn(List.of());
        when(repo.generatedAt()).thenReturn(Optional.empty());
        Suggestions result = service.list();
        assertTrue(result.sources().isEmpty());
        assertNull(result.generatedAt());
    }

    private static ItemRow item(long id, String source, String cover, int rank) {
        return new ItemRow(source, id, "slug-" + id, "Title " + id, "Hyundai", "Tucson", 2020, 1000, "PETROL",
                new BigDecimal("10000"), cover, rank, new BigDecimal("1.5"), 1, 2, 3, null, null, null);
    }
}
