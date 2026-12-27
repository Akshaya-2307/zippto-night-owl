package com.zippto.analytics.service;

import com.zippto.analytics.analytics.SqlFilterBuilder;
import com.zippto.analytics.dto.AnalyticsFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class DeliveryPerformanceService {

    private final JdbcTemplate jdbc;
    private AnalyticsCacheService analyticsCache;

    public DeliveryPerformanceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getOnTimePerformance(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "delivery:onTime", key, () -> computeOnTimePerformance(filter));
    }

    private Map<String, Object> computeOnTimePerformance(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        List<Map<String, Object>> bySegment = jdbc.queryForList("""
            SELECT
                CASE WHEN o.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
                COUNT(*) AS orders,
                SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) AS onTimeOrders,
                SUM(CASE WHEN o.is_on_time = 0 THEN 1 ELSE 0 END) AS lateOrders,
                ROUND(100.0 * SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS onTimePct,
                ROUND(AVG(o.delivered_minutes), 2) AS avgDeliveredMinutes,
                MAX(o.promised_minutes) AS promisedMinutes
            FROM orders o
        """ + expJoin + where + " GROUP BY o.is_night ORDER BY o.is_night DESC", params.toArray());

        List<Map<String, Object>> byCity = jdbc.queryForList("""
            SELECT
                o.city,
                ROUND(100.0 * SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS overallOnTimePct,
                ROUND(100.0 * SUM(CASE WHEN o.is_night = 1 AND o.is_on_time = 1 THEN 1 ELSE 0 END)
                    / NULLIF(SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END), 0), 2) AS nightOnTimePct,
                ROUND(100.0 * SUM(CASE WHEN o.is_night = 0 AND o.is_on_time = 1 THEN 1 ELSE 0 END)
                    / NULLIF(SUM(CASE WHEN o.is_night = 0 THEN 1 ELSE 0 END), 0), 2) AS dayOnTimePct,
                ROUND(AVG(CASE WHEN o.is_night = 1 THEN o.delivered_minutes END), 2) AS nightAvgMin,
                ROUND(AVG(CASE WHEN o.is_night = 0 THEN o.delivered_minutes END), 2) AS dayAvgMin
            FROM orders o
        """ + expJoin + where + " GROUP BY o.city ORDER BY overallOnTimePct DESC", params.toArray());

        List<Map<String, Object>> byHour = jdbc.queryForList("""
            SELECT
                o.order_hour AS hour,
                MAX(o.is_night) AS isNight,
                COUNT(*) AS orders,
                ROUND(100.0 * SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS onTimePct,
                ROUND(AVG(o.delivered_minutes), 2) AS avgDeliveredMinutes,
                MAX(o.promised_minutes) AS promisedMinutes
            FROM orders o
        """ + expJoin + where + " GROUP BY o.order_hour ORDER BY o.order_hour ASC", params.toArray());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bySegment", bySegment);
        out.put("byCity", byCity);
        out.put("byHour", byHour);
        out.put("definition", "On-time delivery = delivered_minutes <= promised_minutes (15 min night, 10 min day).");
        return out;
    }
}
