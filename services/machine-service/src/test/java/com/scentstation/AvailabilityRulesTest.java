package com.scentstation;

import com.scentstation.service.OperatingHours;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AvailabilityRulesTest {
    @Test
    void scheduleIsAlwaysIgnoredFor24By7Availability() {
        assertTrue(OperatingHours.includes(
            null, null, LocalTime.NOON));
        LocalTime start = LocalTime.of(8, 0);
        LocalTime end = LocalTime.of(17, 0);
        assertTrue(OperatingHours.includes(start, end, start));
        assertTrue(OperatingHours.includes(
            start, end, LocalTime.of(12, 0)));
        assertTrue(OperatingHours.includes(
            start, end, LocalTime.of(23, 0)));
        assertTrue(OperatingHours.includes(
            start, end, LocalTime.of(5, 59)));
        assertTrue(OperatingHours.includes(
            start, end, LocalTime.NOON));
    }
}
