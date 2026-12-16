package com.premiumcars.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class RecurringScheduleTest {

    private static RecurringSchedule monthly(int day, LocalDate start, LocalDate end) {
        return new RecurringSchedule(RecurringFrequency.MONTHLY, day, null, start, end);
    }

    @Test
    void testDue_MonthlyStartedMonthsAgoNothingMade_CatchesUpEveryMissedMonth() {
        RecurringSchedule s = monthly(5, LocalDate.of(2026, 9, 10), null);

        assertThat(s.due(null, LocalDate.of(2026, 12, 16))).containsExactly(
                LocalDate.of(2026, 10, 5), LocalDate.of(2026, 11, 5), LocalDate.of(2026, 12, 5));
    }

    @Test
    void testDue_LastMadeThisMonth_NothingDue() {
        RecurringSchedule s = monthly(5, LocalDate.of(2026, 1, 1), null);

        assertThat(s.due(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 16))).isEmpty();
    }

    @Test
    void testDue_DayIsToday_IncludesToday() {
        RecurringSchedule s = monthly(16, LocalDate.of(2026, 12, 1), null);

        assertThat(s.due(null, LocalDate.of(2026, 12, 16))).containsExactly(LocalDate.of(2026, 12, 16));
    }

    @Test
    void testDue_EndDatePassed_StopsAtEnd() {
        RecurringSchedule s = monthly(1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 15));

        assertThat(s.due(null, LocalDate.of(2026, 12, 16))).containsExactly(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1));
    }

    @Test
    void testDue_StartYearsBack_CappedAtMaxCatchUp() {
        RecurringSchedule s = monthly(1, LocalDate.of(2000, 1, 1), null);

        assertThat(s.due(null, LocalDate.of(2026, 12, 16))).hasSize(RecurringSchedule.MAX_CATCH_UP);
    }

    @Test
    void testDue_YearlyOverTwoYears_OnePerYearInItsMonth() {
        RecurringSchedule s = new RecurringSchedule(RecurringFrequency.YEARLY, 20, 3, LocalDate.of(2025, 1, 1), null);

        assertThat(s.due(null, LocalDate.of(2026, 12, 16))).containsExactly(
                LocalDate.of(2025, 3, 20), LocalDate.of(2026, 3, 20));
    }

    @Test
    void testNext_YearlyAfterThisYearsDate_NextYear() {
        RecurringSchedule s = new RecurringSchedule(RecurringFrequency.YEARLY, 20, 3, LocalDate.of(2025, 1, 1), null);

        assertThat(s.next(LocalDate.of(2026, 3, 20))).isEqualTo(LocalDate.of(2027, 3, 20));
    }

    @Test
    void testNext_NothingMadeStartAfterDay_NextMonth() {
        RecurringSchedule s = monthly(5, LocalDate.of(2026, 12, 10), null);

        assertThat(s.next(null)).isEqualTo(LocalDate.of(2027, 1, 5));
    }

    @Test
    void testNext_AfterEndDate_Null() {
        RecurringSchedule s = monthly(5, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

        assertThat(s.next(LocalDate.of(2026, 12, 5))).isNull();
    }
}
