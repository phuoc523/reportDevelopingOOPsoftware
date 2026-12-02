package com.scentstation.reporting.service;

import com.scentstation.reporting.enumtype.ReportPeriod;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/** Pure, shared resolver for the inclusive date window of a reporting period. */
public record ReportPeriodRange(LocalDate start, LocalDate end) {

    public static ReportPeriodRange resolve(
            ReportPeriod period, LocalDate requestedStart, LocalDate requestedEnd, Clock clock) {
        if (period == null) throw new IllegalArgumentException("period is required");
        LocalDate today = LocalDate.now(clock);
        return switch (period) {
            case DAY -> new ReportPeriodRange(today, today);
            case WEEK -> {
                LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                yield new ReportPeriodRange(monday, monday.plusDays(6));
            }
            case MONTH -> new ReportPeriodRange(
                    today.withDayOfMonth(1), today.with(TemporalAdjusters.lastDayOfMonth()));
            case CUSTOM -> {
                if (requestedStart == null || requestedEnd == null) {
                    throw new IllegalArgumentException(
                            "startDate and endDate are required for custom period");
                }
                if (requestedStart.isAfter(requestedEnd)) {
                    throw new IllegalArgumentException("startDate must not be after endDate");
                }
                yield new ReportPeriodRange(requestedStart, requestedEnd);
            }
        };
    }
}
