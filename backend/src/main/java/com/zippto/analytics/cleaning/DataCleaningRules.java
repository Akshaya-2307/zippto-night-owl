package com.zippto.analytics.cleaning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;

/**
 * Pure, deterministic cleaning & normalization utilities for Zippto Night Owl data.
 * Unit-tested independently of the database.
 */
public final class DataCleaningRules {

    public static final LocalDate DATASET_START_DATE = LocalDate.of(2026, 8, 3);
    public static final LocalDateTime LAUNCH_IST = LocalDateTime.of(2026, 9, 28, 0, 0, 0);
    public static final ZoneOffset IST_OFFSET = ZoneOffset.ofHoursMinutes(5, 30);

    private static final DateTimeFormatter APP_DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Map<String, String> CITY_MAP = Map.of(
        "bengaluru", "Bengaluru",
        "bangalore", "Bengaluru",
        "blr", "Bengaluru",
        "mumbai", "Mumbai",
        "bombay", "Mumbai",
        "gurugram", "Gurugram",
        "gurgaon", "Gurugram",
        "hyderabad", "Hyderabad",
        "hyd", "Hyderabad"
    );

    private DataCleaningRules() {}

    public static String normalizeCity(String rawCity) {
        if (rawCity == null || rawCity.isBlank()) {
            throw new IllegalArgumentException("City cannot be null or blank");
        }
        String key = rawCity.trim().toLowerCase(Locale.ROOT);
        String canonical = CITY_MAP.get(key);
        if (canonical == null) {
            throw new IllegalArgumentException("Unrecognized city spelling: '" + rawCity + "'");
        }
        return canonical;
    }

    public static boolean isUtcTimestamp(String rawTimestamp, String sourceSystem) {
        if (rawTimestamp != null && rawTimestamp.trim().endsWith("Z")) {
            return true;
        }
        return sourceSystem != null && "legacy_pos".equalsIgnoreCase(sourceSystem.trim());
    }

    public static LocalDateTime parseToIst(String rawTimestamp, String sourceSystem) {
        String ts = rawTimestamp.trim();
        if (ts.endsWith("Z") || ts.contains("T")) {
            OffsetDateTime odt = OffsetDateTime.parse(ts);
            return odt.withOffsetSameInstant(IST_OFFSET).toLocalDateTime();
        }
        if ("legacy_pos".equalsIgnoreCase(sourceSystem)) {
            return LocalDateTime.parse(ts, APP_DT_FMT).atOffset(ZoneOffset.UTC)
                .withOffsetSameInstant(IST_OFFSET).toLocalDateTime();
        }
        return LocalDateTime.parse(ts, APP_DT_FMT);
    }

    public static boolean isNightOrder(LocalDateTime istTime) {
        int h = istTime.getHour();
        return h >= 0 && h < 4;
    }

    public static boolean isPostLaunch(LocalDateTime istTime) {
        return !istTime.isBefore(LAUNCH_IST);
    }

    public static int computeWeekNumber(LocalDate operatingDate) {
        long days = ChronoUnit.DAYS.between(DATASET_START_DATE, operatingDate);
        return (int) Math.max(1, (days / 7) + 1);
    }

    public static String computeHourBand(int hour) {
        return switch (hour) {
            case 0 -> "00:00-01:00";
            case 1 -> "01:00-02:00";
            case 2 -> "02:00-03:00";
            case 3 -> "03:00-04:00";
            default -> "DAY";
        };
    }

    public static String stripRefundSuffix(String refundOrderId) {
        if (refundOrderId != null && refundOrderId.endsWith("-R")) {
            return refundOrderId.substring(0, refundOrderId.length() - 2);
        }
        return refundOrderId;
    }
}
