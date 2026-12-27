package com.zippto.analytics.service;

import com.zippto.analytics.analytics.SqlFilterBuilder;
import com.zippto.analytics.dto.AnalyticsFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class RevenueAnalyticsService {

    private final JdbcTemplate jdbc;
    private AnalyticsCacheService analyticsCache;

    public RevenueAnalyticsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getGmvAnalytics(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "rev:gmv", key, () -> computeGmvAnalytics(filter));
    }

    private Map<String, Object> computeGmvAnalytics(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        Map<String, Object> totals = jdbc.queryForMap("""
            SELECT
                COUNT(*) AS orders,
                ROUND(SUM(o.gmv), 2) AS grossGmv,
                ROUND(SUM(o.discount), 2) AS discounts,
                ROUND(SUM(o.delivery_fee), 2) AS deliveryFees,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS netGmv
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where, params.toArray());

        List<Map<String, Object>> byCity = jdbc.queryForList("""
            SELECT
                o.city,
                COUNT(*) AS orders,
                ROUND(SUM(o.gmv), 2) AS grossGmv,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS netGmv,
                ROUND(AVG(o.gmv), 2) AS aov
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + """
            GROUP BY o.city
            ORDER BY netGmv DESC
        """, params.toArray());

        for (int i = 0; i < byCity.size(); i++) {
            byCity.get(i).put("rank", i + 1);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totals", totals);
        out.put("byCity", byCity);
        return out;
    }

    public Map<String, Object> getAovAnalytics(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "rev:aov", key, () -> computeAovAnalytics(filter));
    }

    private Map<String, Object> computeAovAnalytics(AnalyticsFilter filter) {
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
                ROUND(SUM(o.gmv), 2) AS totalGmv,
                ROUND(AVG(o.gmv), 2) AS aov,
                ROUND(MIN(o.gmv), 2) AS minGmv,
                ROUND(MAX(o.gmv), 2) AS maxGmv
            FROM orders o
        """ + expJoin + where + " GROUP BY o.is_night ORDER BY o.is_night DESC", params.toArray());

        List<Map<String, Object>> byCity = jdbc.queryForList("""
            SELECT
                o.city,
                ROUND(AVG(o.gmv), 2) AS overallAov,
                ROUND(AVG(CASE WHEN o.is_night = 1 THEN o.gmv END), 2) AS nightAov,
                ROUND(AVG(CASE WHEN o.is_night = 0 THEN o.gmv END), 2) AS dayAov
            FROM orders o
        """ + expJoin + where + " GROUP BY o.city ORDER BY overallAov DESC", params.toArray());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bySegment", bySegment);
        out.put("byCity", byCity);
        return out;
    }

    public Map<String, Object> getRefundAnalytics(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "rev:refunds", key, () -> computeRefundAnalytics(filter));
    }

    private Map<String, Object> computeRefundAnalytics(AnalyticsFilter filter) {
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
                COUNT(r.refund_id) AS refundCount,
                SUM(CASE WHEN r.is_full_refund = 1 THEN 1 ELSE 0 END) AS fullRefunds,
                ROUND(SUM(o.gmv), 2) AS totalGmv,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refundedGmv,
                ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / NULLIF(SUM(o.gmv), 0), 2) AS refundRatePct,
                ROUND(100.0 * COUNT(r.refund_id) / COUNT(*), 2) AS refundOrderPct
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + " GROUP BY o.is_night ORDER BY o.is_night DESC", params.toArray());

        List<Map<String, Object>> byCity = jdbc.queryForList("""
            SELECT
                o.city,
                ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / NULLIF(SUM(o.gmv), 0), 2) AS overallRefundRatePct,
                ROUND(100.0 * COALESCE(SUM(CASE WHEN o.is_night = 1 THEN r.refund_amount ELSE 0 END), 0)
                    / NULLIF(SUM(CASE WHEN o.is_night = 1 THEN o.gmv ELSE 0 END), 0), 2) AS nightRefundRatePct,
                ROUND(100.0 * COALESCE(SUM(CASE WHEN o.is_night = 0 THEN r.refund_amount ELSE 0 END), 0)
                    / NULLIF(SUM(CASE WHEN o.is_night = 0 THEN o.gmv ELSE 0 END), 0), 2) AS dayRefundRatePct,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refundedGmv
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + " GROUP BY o.city ORDER BY overallRefundRatePct DESC", params.toArray());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bySegment", bySegment);
        out.put("byCity", byCity);
        out.put("attributionNote", "Refunds are joined by parent order_id and attributed to the parent order's IST date, hour, and city.");
        return out;
    }
}
