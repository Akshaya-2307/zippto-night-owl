package com.zippto.analytics.dto;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

/**
 * Shared global dashboard filter bound and validated from query parameters across analytics endpoints.
 */
public record AnalyticsFilter(
    String city,
    LocalDate startDate,
    LocalDate endDate,
    Integer week,
    String hourBand,
    String nightDay,
    String experimentGroup,
    String storeId,
    String period
) {
    private static final Set<String> VALID_NIGHT_DAY = Set.of("NIGHT", "DAY");
    private static final Set<String> VALID_PERIOD = Set.of("ALL", "POST_LAUNCH", "PRE_LAUNCH");
    private static final Set<String> VALID_EXP_GROUPS = Set.of("free_delivery", "control");

    public static AnalyticsFilter of(
        String city,
        String startDate,
        String endDate,
        Integer week,
        String hourBand,
        String nightDay,
        String experimentGroup,
        String storeId,
        String period
    ) {
        LocalDate start = parseDate(startDate, "startDate");
        LocalDate end = parseDate(endDate, "endDate");
        if (start != null && end != null && start.isAfter(end)) {
            throw new IllegalArgumentException("startDate cannot be after endDate.");
        }
        if (week != null && (week < 1 || week > 16)) {
            throw new IllegalArgumentException("week must be between 1 and 16.");
        }
        String nd = blankToNull(nightDay);
        if (nd != null && !VALID_NIGHT_DAY.contains(nd.toUpperCase())) {
            throw new IllegalArgumentException("nightDay must be ALL, NIGHT, or DAY.");
        }
        String per = blankToNull(period);
        if (per != null && !VALID_PERIOD.contains(per.toUpperCase())) {
            throw new IllegalArgumentException("period must be ALL, POST_LAUNCH, or PRE_LAUNCH.");
        }
        String exp = blankToNull(experimentGroup);
        if (exp != null && !VALID_EXP_GROUPS.contains(exp)) {
            throw new IllegalArgumentException("experimentGroup must be ALL, free_delivery, or control.");
        }

        return new AnalyticsFilter(
            blankToNull(city),
            start,
            end,
            week,
            blankToNull(hourBand),
            nd == null ? null : nd.toUpperCase(),
            exp,
            blankToNull(storeId),
            per == null ? null : per.toUpperCase()
        );
    }

    public static AnalyticsFilter empty() {
        return new AnalyticsFilter(null, null, null, null, null, null, null, null, null);
    }

    public String cacheKey() {
        return String.join("|",
            city == null ? "*" : city,
            startDate == null ? "*" : startDate.toString(),
            endDate == null ? "*" : endDate.toString(),
            week == null ? "*" : week.toString(),
            hourBand == null ? "*" : hourBand,
            nightDay == null ? "*" : nightDay,
            experimentGroup == null ? "*" : experimentGroup,
            storeId == null ? "*" : storeId,
            period == null ? "DEFAULT" : period
        );
    }

    public boolean hasCity() { return city != null && !"ALL".equalsIgnoreCase(city); }
    public boolean hasStore() { return storeId != null && !"ALL".equalsIgnoreCase(storeId); }
    public boolean hasExperimentGroup() { return experimentGroup != null && !"ALL".equalsIgnoreCase(experimentGroup); }
    public boolean hasHourBand() { return hourBand != null && !"ALL".equalsIgnoreCase(hourBand); }
    public boolean hasNightDay() { return nightDay != null && !"ALL".equalsIgnoreCase(nightDay); }
    public boolean hasWeek() { return week != null && week >= 1 && week <= 16; }

    private static String blankToNull(String s) {
        if (s == null || s.isBlank() || "ALL".equalsIgnoreCase(s.trim())) return null;
        return s.trim();
    }

    private static LocalDate parseDate(String s, String fieldName) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid " + fieldName + " format. Expected YYYY-MM-DD.");
        }
    }
}
