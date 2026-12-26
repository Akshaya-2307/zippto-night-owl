package com.zippto.analytics.dto;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class AnalyticsFilterTest {

    @Test
    void parsesValidFilterAndNormalizesAll() {
        AnalyticsFilter f = AnalyticsFilter.of(
            "Bengaluru", "2026-09-28", "2026-11-22", 10, "00:00-01:00", "night", "free_delivery", "ALL", "post_launch"
        );
        assertTrue(f.hasCity());
        assertEquals("Bengaluru", f.city());
        assertEquals(LocalDate.of(2026, 9, 28), f.startDate());
        assertEquals(LocalDate.of(2026, 11, 22), f.endDate());
        assertTrue(f.hasWeek());
        assertEquals("NIGHT", f.nightDay());
        assertEquals("POST_LAUNCH", f.period());
        assertFalse(f.hasStore());
    }

    @Test
    void rejectsInvalidDateRangeAndInputs() {
        assertThrows(IllegalArgumentException.class, () ->
            AnalyticsFilter.of(null, "2026-11-01", "2026-10-01", null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () ->
            AnalyticsFilter.of(null, "not-a-date", null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () ->
            AnalyticsFilter.of(null, null, null, 20, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () ->
            AnalyticsFilter.of(null, null, null, null, null, "INVALID", null, null, null));
    }
}
