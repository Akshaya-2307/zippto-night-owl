package com.zippto.analytics.analytics;

import com.zippto.analytics.dto.AnalyticsFilter;

import java.util.List;

/**
 * Helper to translate AnalyticsFilter into safe parameterized SQL WHERE predicates.
 */
public final class SqlFilterBuilder {

    private SqlFilterBuilder() {}

    public static void appendOrderFilters(
        String alias,
        AnalyticsFilter f,
        boolean defaultPostLaunchOnly,
        boolean includeExperimentJoinNeeded,
        StringBuilder where,
        List<Object> params
    ) {
        where.append(" WHERE ").append(alias).append(".status = 'DELIVERED' ");

        if (f == null) {
            if (defaultPostLaunchOnly) {
                where.append(" AND ").append(alias).append(".is_post_launch = 1 ");
            }
            return;
        }

        // Period handling
        if (f.period() != null) {
            if ("POST_LAUNCH".equalsIgnoreCase(f.period())) {
                where.append(" AND ").append(alias).append(".is_post_launch = 1 ");
            } else if ("PRE_LAUNCH".equalsIgnoreCase(f.period())) {
                where.append(" AND ").append(alias).append(".is_post_launch = 0 ");
            }
            // "ALL" adds no period predicate
        } else if (defaultPostLaunchOnly && f.startDate() == null && f.endDate() == null && !f.hasWeek()) {
            where.append(" AND ").append(alias).append(".is_post_launch = 1 ");
        }

        if (f.hasCity()) {
            where.append(" AND ").append(alias).append(".city = ? ");
            params.add(f.city());
        }
        if (f.hasStore()) {
            where.append(" AND ").append(alias).append(".store_id = ? ");
            params.add(f.storeId());
        }
        if (f.startDate() != null) {
            where.append(" AND ").append(alias).append(".operating_date >= ? ");
            params.add(java.sql.Date.valueOf(f.startDate()));
        }
        if (f.endDate() != null) {
            where.append(" AND ").append(alias).append(".operating_date <= ? ");
            params.add(java.sql.Date.valueOf(f.endDate()));
        }
        if (f.hasWeek()) {
            where.append(" AND ").append(alias).append(".week_number = ? ");
            params.add(f.week());
        }
        if (f.hasHourBand()) {
            where.append(" AND ").append(alias).append(".hour_band = ? ");
            params.add(f.hourBand());
        }
        if (f.hasNightDay()) {
            if ("NIGHT".equalsIgnoreCase(f.nightDay())) {
                where.append(" AND ").append(alias).append(".is_night = 1 ");
            } else if ("DAY".equalsIgnoreCase(f.nightDay())) {
                where.append(" AND ").append(alias).append(".is_night = 0 ");
            }
        }
        if (includeExperimentJoinNeeded && f.hasExperimentGroup()) {
            where.append(" AND ea.experiment_group = ? ");
            params.add(f.experimentGroup());
        }
    }
}
