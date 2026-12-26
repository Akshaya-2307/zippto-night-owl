package com.zippto.analytics.cleaning;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class DataCleaningRulesTest {

    @Test
    void normalizesAllCityVariants() {
        assertEquals("Bengaluru", DataCleaningRules.normalizeCity("bengaluru "));
        assertEquals("Bengaluru", DataCleaningRules.normalizeCity("Bangalore"));
        assertEquals("Bengaluru", DataCleaningRules.normalizeCity("BLR"));
        assertEquals("Mumbai", DataCleaningRules.normalizeCity("Bombay"));
        assertEquals("Mumbai", DataCleaningRules.normalizeCity("mumbai"));
        assertEquals("Gurugram", DataCleaningRules.normalizeCity("Gurgaon"));
        assertEquals("Gurugram", DataCleaningRules.normalizeCity("gurugram"));
        assertEquals("Hyderabad", DataCleaningRules.normalizeCity("Hyd"));
        assertEquals("Hyderabad", DataCleaningRules.normalizeCity("hyderabad "));
    }

    @Test
    void convertsUtcToIstCorrectlyAndClassifiesNight() {
        // 2026-10-10T20:00:00Z -> 2026-10-11 01:30:00 IST (NIGHT!)
        assertTrue(DataCleaningRules.isUtcTimestamp("2026-10-10T20:00:00Z", "legacy_pos"));
        LocalDateTime ist = DataCleaningRules.parseToIst("2026-10-10T20:00:00Z", "legacy_pos");
        assertEquals(LocalDateTime.of(2026, 10, 11, 1, 30, 0), ist);
        assertTrue(DataCleaningRules.isNightOrder(ist));
        assertEquals("01:00-02:00", DataCleaningRules.computeHourBand(ist.getHour()));

        // 2026-10-10T01:30:00Z -> 2026-10-10 07:00:00 IST (DAY!)
        LocalDateTime dayIst = DataCleaningRules.parseToIst("2026-10-10T01:30:00Z", "legacy_pos");
        assertEquals(LocalDateTime.of(2026, 10, 10, 7, 0, 0), dayIst);
        assertFalse(DataCleaningRules.isNightOrder(dayIst));
        assertEquals("DAY", DataCleaningRules.computeHourBand(dayIst.getHour()));
    }

    @Test
    void checksPostLaunchAndWeekNumberBoundaries() {
        assertFalse(DataCleaningRules.isPostLaunch(LocalDateTime.of(2026, 9, 27, 23, 59, 59)));
        assertTrue(DataCleaningRules.isPostLaunch(LocalDateTime.of(2026, 9, 28, 0, 0, 0)));
        assertEquals(1, DataCleaningRules.computeWeekNumber(LocalDate.of(2026, 8, 3)));
        assertEquals(8, DataCleaningRules.computeWeekNumber(LocalDate.of(2026, 9, 27)));
        assertEquals(9, DataCleaningRules.computeWeekNumber(LocalDate.of(2026, 9, 28)));
        assertEquals(16, DataCleaningRules.computeWeekNumber(LocalDate.of(2026, 11, 22)));
    }

    @Test
    void stripsRefundSuffix() {
        assertEquals("O0306630", DataCleaningRules.stripRefundSuffix("O0306630-R"));
        assertEquals("O0306630", DataCleaningRules.stripRefundSuffix("O0306630"));
    }
}
