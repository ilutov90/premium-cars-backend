package com.premiumcars.finance;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * The dates a repeating item falls on: MONTHLY on {@code dayOfMonth} of every month, YEARLY on {@code dayOfMonth} of
 * {@code month}; never before {@code startDate} nor after {@code endDate} (null = no end). Days stop at 28, so every
 * month has the day.
 */
record RecurringSchedule(RecurringFrequency frequency, int dayOfMonth, Integer month, LocalDate startDate,
                         LocalDate endDate) {

    /** At most this many entries are made for one item in one go (a start date years back). */
    static final int MAX_CATCH_UP = 120;

    /**
     * The dates after {@code lastMade} (null = none made yet) up to and including {@code today}, oldest first: the
     * entries still to make, the missed ones included; at most {@link #MAX_CATCH_UP}.
     */
    List<LocalDate> due(LocalDate lastMade, LocalDate today) {
        List<LocalDate> dates = new ArrayList<>();
        LocalDate d = next(lastMade);
        while (d != null && !d.isAfter(today) && dates.size() < MAX_CATCH_UP) {
            dates.add(d);
            d = next(d);
        }
        return dates;
    }

    /** The first date after {@code after} (null = from the start date on); null when the item has ended by then. */
    LocalDate next(LocalDate after) {
        LocalDate from = after == null || after.isBefore(startDate) ? startDate : after.plusDays(1);
        YearMonth ym = YearMonth.from(from);
        for (int i = 0; i <= 24; i++, ym = ym.plusMonths(1)) {
            if (frequency == RecurringFrequency.YEARLY && (month == null || ym.getMonthValue() != month)) {
                continue;
            }
            LocalDate d = ym.atDay(dayOfMonth);
            if (d.isBefore(from)) {
                continue;
            }
            return endDate != null && d.isAfter(endDate) ? null : d;
        }
        return null;
    }
}
