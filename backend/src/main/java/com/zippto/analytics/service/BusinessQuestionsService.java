package com.zippto.analytics.service;

import com.zippto.analytics.dto.AnalyticsFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Computes all 12 official business questions live from MySQL 8 with full auditability
 * (metric name, result, explanation, SQL query, API endpoint, date range, population).
 */
@Service
public class BusinessQuestionsService {

    private final JdbcTemplate jdbc;
    private final ContributionMarginService marginService;
    private final ExperimentAnalysisService experimentService;
    private final DatasetImportService importService;
    private AnalyticsCacheService analyticsCache;

    public BusinessQuestionsService(
        JdbcTemplate jdbc,
        ContributionMarginService marginService,
        ExperimentAnalysisService experimentService,
        DatasetImportService importService
    ) {
        this.jdbc = jdbc;
        this.marginService = marginService;
        this.experimentService = experimentService;
        this.importService = importService;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public List<Map<String, Object>> getAll12Answers() {
        return AnalyticsCacheService.cached(analyticsCache, "questions:all12", "latest",
            () -> getAll12Answers(null, null, null));
    }

    public List<Map<String, Object>> getAll12Answers(
        Map<String, Object> precomputedCmSummary,
        List<Map<String, Object>> precomputedCityMargins,
        Map<String, Object> precomputedExpSummary
    ) {
        List<Map<String, Object>> list = new ArrayList<>();

        // Q1
        Long q1 = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED'", Long.class);
        list.add(q(1, "Total Delivered Orders (Cleaned, 16 Weeks)",
            String.format("%,d", q1 == null ? 0 : q1),
            q1 == null ? 0 : q1,
            "All cleaned, deduplicated, non-test DELIVERED orders across Weeks 1-16 (IST).",
            "SELECT COUNT(*) AS total_delivered_orders FROM orders WHERE status = 'DELIVERED';",
            "/api/orders/summary",
            "2026-08-03 to 2026-11-22 IST",
            "All cleaned delivered orders (excluding duplicates, test rows, cancelled, refund rows)"));

        // Q2
        List<Map<String, Object>> q2Rows = jdbc.queryForList("""
            SELECT o.city,
                   ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS netGmv
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
            WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1
            GROUP BY o.city
            ORDER BY netGmv DESC
        """);
        StringBuilder q2Str = new StringBuilder();
        for (int i = 0; i < q2Rows.size(); i++) {
            if (i > 0) q2Str.append(" | ");
            q2Str.append(i + 1).append(". ").append(q2Rows.get(i).get("city"))
                .append(": INR ").append(fmtInr(q2Rows.get(i).get("netGmv")));
        }
        list.add(q(2, "Net GMV by City Since Launch (Ranked)",
            q2Str.isEmpty() ? "No post-launch orders loaded" : q2Str.toString(),
            q2Rows,
            "Net GMV = GMV minus refunds (attributed to parent order's IST date & city), ranked highest to lowest.",
            "SELECT o.city, ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS net_gmv FROM orders o LEFT JOIN refunds r ON r.order_id = o.order_id WHERE o.status='DELIVERED' AND o.is_post_launch=1 GROUP BY o.city ORDER BY net_gmv DESC;",
            "/api/analytics/gmv",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch delivered orders with refunds joined by parent order_id"));

        // Q3
        Map<String, Object> q3Row = jdbc.queryForMap("""
            SELECT COALESCE(SUM(CASE WHEN is_night = 1 THEN 1 ELSE 0 END), 0) AS nightOrders,
                   COUNT(*) AS totalOrders,
                   COALESCE(ROUND(100.0 * SUM(CASE WHEN is_night = 1 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2), 0) AS sharePct
            FROM orders
            WHERE status = 'DELIVERED' AND is_post_launch = 1
        """);
        list.add(q(3, "Night Order Share Since Launch (%)",
            q3Row.get("sharePct") + "% (" + String.format("%,d", toLong(q3Row.get("nightOrders")))
                + " of " + String.format("%,d", toLong(q3Row.get("totalOrders"))) + ")",
            q3Row,
            "Percentage of delivered orders placed between 00:00 and 04:00 IST since launch (Week 9+).",
            "SELECT ROUND(100.0 * SUM(CASE WHEN is_night=1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS night_order_share_pct FROM orders WHERE status='DELIVERED' AND is_post_launch=1;",
            "/api/orders/night-vs-day",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch delivered orders"));

        // Q4
        List<Map<String, Object>> q4Rows = jdbc.queryForList("""
            SELECT CASE WHEN is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
                   ROUND(AVG(gmv), 2) AS aov
            FROM orders
            WHERE status = 'DELIVERED' AND is_post_launch = 1
            GROUP BY is_night ORDER BY is_night DESC
        """);
        list.add(q(4, "Average Order Value (GMV) – Night vs Day",
            q4Rows.isEmpty() ? "No data" : formatPair(q4Rows, "aov", "INR "),
            q4Rows,
            "AOV = Total GMV / Delivered order count, computed separately for night (00:00-04:00 IST) and day.",
            "SELECT CASE WHEN is_night=1 THEN 'NIGHT' ELSE 'DAY' END AS segment, ROUND(AVG(gmv), 2) AS aov FROM orders WHERE status='DELIVERED' AND is_post_launch=1 GROUP BY is_night;",
            "/api/analytics/aov",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch delivered orders"));

        // Q5
        List<Map<String, Object>> q5Rows = jdbc.queryForList("""
            SELECT CASE WHEN is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
                   ROUND(100.0 * SUM(CASE WHEN is_on_time = 1 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2) AS onTimePct
            FROM orders
            WHERE status = 'DELIVERED' AND is_post_launch = 1
            GROUP BY is_night ORDER BY is_night DESC
        """);
        list.add(q(5, "On-Time Delivery % – Night vs Day",
            q5Rows.isEmpty() ? "No data" : formatPairSuffix(q5Rows, "onTimePct", "%"),
            q5Rows,
            "On-time = delivered_minutes <= promised_minutes (15 min promised at night, 10 min during day).",
            "SELECT CASE WHEN is_night=1 THEN 'NIGHT' ELSE 'DAY' END AS segment, ROUND(100.0 * SUM(CASE WHEN is_on_time=1 THEN 1 ELSE 0 END)/COUNT(*), 2) AS on_time_pct FROM orders WHERE status='DELIVERED' AND is_post_launch=1 GROUP BY is_night;",
            "/api/delivery/on-time-performance",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch delivered orders"));

        // Q6
        Map<String, Object> cmSummary = precomputedCmSummary != null
            ? precomputedCmSummary
            : marginService.getContributionMarginSummary(
                AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH"));
        list.add(q(6, "Contribution Margin per Order – Night vs Day",
            "Night: INR " + cmSummary.get("nightMarginPerOrder") + " | Day: INR " + cmSummary.get("dayMarginPerOrder"),
            Map.of(
                "nightMarginPerOrder", cmSummary.get("nightMarginPerOrder"),
                "dayMarginPerOrder", cmSummary.get("dayMarginPerOrder"),
                "nightTotalMargin", cmSummary.get("nightContributionMargin"),
                "dayTotalMargin", cmSummary.get("dayContributionMargin"),
                "storeNightCost", cmSummary.get("storeNightCost")
            ),
            "Net revenue = 22%*(GMV - Discount) + Delivery Fee. Minus rider cost, INR 7 packaging, and all store-night costs (INR 2,300/store-night across all 16 night-enabled stores including any 0-order store-nights).",
            "See database/analytical_queries.sql (Q6 CTE joining orders, rider_costs, packaging_costs, store_night_costs).",
            "/api/analytics/contribution-margin",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch delivered orders + all 896 night-enabled store-nights"));

        // Q7
        List<Map<String, Object>> cityMargins = precomputedCityMargins != null
            ? new ArrayList<>(precomputedCityMargins)
            : marginService.getMarginByCity(
                AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH"));
        cityMargins.sort(Comparator.comparing(m -> OrderAnalyticsService.toBd(m.get("nightMarginPerOrder"))));
        Map<String, Object> worstCity = cityMargins.isEmpty() ? Map.of() : cityMargins.get(0);
        list.add(q(7, "City with Most Negative Night Margin/Order",
            worstCity.isEmpty() ? "No data" : worstCity.get("city") + " (INR " + worstCity.get("nightMarginPerOrder") + " / night order)",
            cityMargins,
            "City with the lowest (most negative) contribution margin per night order after allocating its 4 night-enabled stores' INR 2,300/night fixed costs.",
            "See database/analytical_queries.sql (Q7 CTE ordered by margin_per_night_order ASC).",
            "/api/analytics/margin-by-city",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch night delivered orders + city store-nights"));

        // Q8
        Map<String, Object> q8Row = jdbc.queryForMap("""
            SELECT COUNT(*) AS nightCustomers,
                   COALESCE(SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END), 0) AS repeatNightCustomers,
                   COALESCE(ROUND(100.0 * SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2), 0) AS repeatRatePct
            FROM (
                SELECT customer_id, COUNT(*) AS cnt
                FROM orders
                WHERE status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 1
                GROUP BY customer_id
            ) t
        """);
        list.add(q(8, "Night Repeat Rate Since Launch (%)",
            q8Row.get("repeatRatePct") + "% (" + String.format("%,d", toLong(q8Row.get("repeatNightCustomers")))
                + " / " + String.format("%,d", toLong(q8Row.get("nightCustomers"))) + " buyers)",
            q8Row,
            "Share of customers with >= 1 night order since launch who placed >= 2 night orders.",
            "WITH cn AS (SELECT customer_id, COUNT(*) cnt FROM orders WHERE status='DELIVERED' AND is_post_launch=1 AND is_night=1 GROUP BY customer_id) SELECT ROUND(100.0*SUM(CASE WHEN cnt>=2 THEN 1 ELSE 0 END)/COUNT(*), 2) FROM cn;",
            "/api/customers/night-repeat-rate",
            "2026-09-28 to 2026-11-22 IST",
            "Customers with >= 1 post-launch night delivered order"));

        // Q9
        List<Map<String, Object>> q9Rows = jdbc.queryForList("""
            SELECT CASE WHEN o.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
                   ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / NULLIF(SUM(o.gmv), 0), 2) AS refundRatePct
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
            WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1
            GROUP BY o.is_night ORDER BY o.is_night DESC
        """);
        list.add(q(9, "Refund Rate (Refunded GMV / GMV %) – Night vs Day",
            q9Rows.isEmpty() ? "No data" : formatPairSuffix(q9Rows, "refundRatePct", "%"),
            q9Rows,
            "Refunds joined by parent order_id so refund timing never shifts attribution across night/day or launch boundaries.",
            "SELECT CASE WHEN o.is_night=1 THEN 'NIGHT' ELSE 'DAY' END AS segment, ROUND(100.0*COALESCE(SUM(r.refund_amount),0)/SUM(o.gmv), 2) AS refund_rate_pct FROM orders o LEFT JOIN refunds r ON r.order_id=o.order_id WHERE o.status='DELIVERED' AND o.is_post_launch=1 GROUP BY o.is_night;",
            "/api/analytics/refunds",
            "2026-09-28 to 2026-11-22 IST",
            "Post-launch delivered orders and linked refunds"));

        // Q10
        Map<String, Object> imp = importService.getLatestStatus();
        int dups = ((Number) imp.getOrDefault("duplicateRowsRemoved", 0)).intValue();
        list.add(q(10, "Duplicate Order Rows Removed",
            String.format("%,d", dups),
            Map.of("duplicateRowsRemoved", dups, "rawRowCount", imp.getOrDefault("rawRowCount", 0)),
            "Duplicates identified by order_id after city spelling normalization and UTC->IST conversion (exact full-row duplicates alone miss city/timezone variants).",
            "SELECT duplicate_rows_removed FROM import_runs ORDER BY started_at DESC LIMIT 1;",
            "/api/data-quality/summary",
            "Full raw file (orders.csv)",
            "All raw order rows"));

        // Q11
        int utcRows = ((Number) imp.getOrDefault("utcRawRowCount", 0)).intValue();
        list.add(q(11, "Raw Rows Stamped in UTC",
            String.format("%,d", utcRows),
            Map.of("utcRawRowCount", utcRows, "rawRowCount", imp.getOrDefault("rawRowCount", 0)),
            "Count of raw rows in orders.csv whose source_system = 'legacy_pos' (ISO-8601 UTC timestamps ending in 'Z'), normalized to IST (+05:30) prior to classification.",
            "SELECT utc_raw_row_count FROM import_runs ORDER BY started_at DESC LIMIT 1;",
            "/api/data-quality/summary",
            "Full raw file (orders.csv)",
            "All raw order rows"));

        // Q12
        Map<String, Object> exp = precomputedExpSummary != null
            ? precomputedExpSummary
            : experimentService.getSummary(null);
        if (exp.containsKey("nightOrdersPerUser")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> nightMetric = (Map<String, Object>) exp.get("nightOrdersPerUser");
            list.add(q(12, "Experiment: Night Orders per Assigned User & % Lift",
                "Free Delivery: " + nightMetric.get("treatmentMean") + " | Control: " + nightMetric.get("controlMean")
                    + " | Lift: +" + nightMetric.get("relativeLiftPct") + "% (p " + nightMetric.get("pValueDisplay") + ")",
                nightMetric,
                "Intention-to-Treat (ITT) analysis using ALL assigned users in the denominator, including 0-order users.",
                "See database/analytical_queries.sql (Q12 CTE LEFT JOINing experiment_assignments to post-launch night delivered orders).",
                "/api/experiment/summary",
                "2026-09-28 to 2026-11-22 IST",
                "All assigned users"));
        } else {
            list.add(q(12, "Experiment: Night Orders per Assigned User & % Lift",
                "No experiment data loaded",
                Map.of(),
                "Intention-to-Treat (ITT) analysis using ALL assigned users in the denominator.",
                "See database/analytical_queries.sql (Q12).",
                "/api/experiment/summary",
                "2026-09-28 to 2026-11-22 IST",
                "All assigned users"));
        }

        return list;
    }

    private Map<String, Object> q(
        int num, String name, String display, Object value,
        String explanation, String sql, String endpoint, String dateRange, String population
    ) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("number", num);
        m.put("code", "Q" + num);
        m.put("metricName", name);
        m.put("resultDisplay", display);
        m.put("resultData", value);
        m.put("explanation", explanation);
        m.put("sqlQuery", sql);
        m.put("apiEndpoint", endpoint);
        m.put("dateRange", dateRange);
        m.put("population", population);
        return m;
    }

    private String formatPair(List<Map<String, Object>> rows, String key, String prefix) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(rows.get(i).get("segment")).append(": ").append(prefix).append(rows.get(i).get(key));
        }
        return sb.toString();
    }

    private String formatPairSuffix(List<Map<String, Object>> rows, String key, String suffix) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(rows.get(i).get("segment")).append(": ").append(rows.get(i).get(key)).append(suffix);
        }
        return sb.toString();
    }

    private String fmtInr(Object v) {
        BigDecimal bd = OrderAnalyticsService.toBd(v).setScale(2, RoundingMode.HALF_UP);
        return String.format("%,.2f", bd);
    }

    private long toLong(Object v) {
        return OrderAnalyticsService.toLong(v);
    }
}
