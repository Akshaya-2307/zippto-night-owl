package com.zippto.analytics.service;

import com.zippto.analytics.analytics.SqlFilterBuilder;
import com.zippto.analytics.dto.AnalyticsFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
public class OrderAnalyticsService {

    private final JdbcTemplate jdbc;
    private AnalyticsCacheService analyticsCache;

    public OrderAnalyticsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getFilterOptions() {
        return AnalyticsCacheService.cached(analyticsCache, "orders:filters", "all", this::computeFilterOptions);
    }

    private Map<String, Object> computeFilterOptions() {
        CompletableFuture<List<String>> citiesFut = CompletableFuture.supplyAsync(() ->
            jdbc.queryForList("SELECT DISTINCT city FROM stores ORDER BY city", String.class));
        CompletableFuture<List<Map<String, Object>>> storesFut = CompletableFuture.supplyAsync(() ->
            jdbc.queryForList("SELECT store_id AS storeId, city, night_enabled AS nightEnabled FROM stores ORDER BY city, store_id"));
        CompletableFuture<List<Map<String, Object>>> weeksFut = CompletableFuture.supplyAsync(() ->
            jdbc.queryForList("SELECT DISTINCT week_number AS week, MIN(operating_date) AS startDate, MAX(operating_date) AS endDate, MAX(is_post_launch) AS isPostLaunch FROM orders WHERE status = 'DELIVERED' GROUP BY week_number ORDER BY week_number"));

        List<Map<String, Object>> weeks = weeksFut.join();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cities", citiesFut.join());
        out.put("stores", storesFut.join());
        out.put("weeks", weeks);
        out.put("hourBands", List.of("00:00-01:00", "01:00-02:00", "02:00-03:00", "03:00-04:00", "DAY"));
        out.put("experimentGroups", List.of("free_delivery", "control"));
        out.put("minDate", weeks.isEmpty() ? null : weeks.get(0).get("startDate"));
        out.put("maxDate", weeks.isEmpty() ? null : weeks.get(weeks.size() - 1).get("endDate"));
        return out;
    }

    public Map<String, Object> getOverview(AnalyticsFilter filter, ContributionMarginService marginService) {
        return getOverview(filter, marginService, null);
    }

    public Map<String, Object> getOverview(
        AnalyticsFilter filter,
        ContributionMarginService marginService,
        Map<String, Object> precomputedMarginSummary
    ) {
        if (precomputedMarginSummary != null) {
            return computeOverview(filter, marginService, precomputedMarginSummary);
        }
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "orders:overview", key,
            () -> computeOverview(filter, marginService, null));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> computeOverview(
        AnalyticsFilter filter,
        ContributionMarginService marginService,
        Map<String, Object> precomputedMarginSummary
    ) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);

        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        // Reuses ContributionMarginService segment aggregation (eliminates duplicate 2.8s orders scan)
        // while fetching customer repeat + unique customer counts concurrently.
        CompletableFuture<Map<String, Object>> marginFut = precomputedMarginSummary != null
            ? CompletableFuture.completedFuture(precomputedMarginSummary)
            : CompletableFuture.supplyAsync(() -> marginService.getContributionMarginSummary(filter));

        CompletableFuture<Map<String, Object>> repeatFut = CompletableFuture.supplyAsync(() -> jdbc.queryForMap("""
            SELECT
                COUNT(*) AS uniqueCustomers,
                COALESCE(SUM(CASE WHEN totCnt >= 2 THEN 1 ELSE 0 END), 0) AS repeatCustomers,
                COALESCE(SUM(CASE WHEN nightCnt >= 1 THEN 1 ELSE 0 END), 0) AS nightCustomers,
                COALESCE(SUM(CASE WHEN nightCnt >= 2 THEN 1 ELSE 0 END), 0) AS repeatNightCustomers
            FROM (
                SELECT o.customer_id,
                       COUNT(*) AS totCnt,
                       SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightCnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.customer_id) t", params.toArray()));

        Map<String, Object> marginSummary = marginFut.join();
        Map<String, Object> repeatRow = repeatFut.join();

        List<Map<String, Object>> segs = (List<Map<String, Object>>) marginSummary.getOrDefault("segments", List.of());
        long nightOrders = 0L, dayOrders = 0L;
        for (Map<String, Object> s : segs) {
            if ("NIGHT".equals(s.get("segment"))) nightOrders = toLong(s.get("orders"));
            else if ("DAY".equals(s.get("segment"))) dayOrders = toLong(s.get("orders"));
        }

        long totalOrders = toLong(marginSummary.get("totalOrders"));
        long onTimeOrders = toLong(marginSummary.get("totalOnTimeOrders"));
        long uniqueCustomers = toLong(repeatRow.get("uniqueCustomers"));
        long repeatCount = toLong(repeatRow.get("repeatCustomers"));
        long nightCustomers = toLong(repeatRow.get("nightCustomers"));
        long repeatNightCustomers = toLong(repeatRow.get("repeatNightCustomers"));
        BigDecimal grossGmv = toBd(marginSummary.get("totalGmv"));
        BigDecimal refunds = toBd(marginSummary.get("totalRefunds"));
        BigDecimal netGmv = grossGmv.subtract(refunds);
        BigDecimal aov = totalOrders > 0
            ? grossGmv.divide(BigDecimal.valueOf(totalOrders), 2, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalDeliveredOrders", totalOrders);
        out.put("nightOrders", nightOrders);
        out.put("dayOrders", dayOrders);
        out.put("nightOrderSharePct", pct(nightOrders, totalOrders));
        out.put("grossGmv", round2(grossGmv));
        out.put("refunds", round2(refunds));
        out.put("netGmv", round2(netGmv));
        out.put("netRevenue", marginSummary.get("totalNetRevenue"));
        out.put("discounts", round2(toBd(marginSummary.get("totalDiscounts"))));
        out.put("deliveryFees", round2(toBd(marginSummary.get("totalDeliveryFees"))));
        out.put("aov", aov);
        out.put("onTimePct", pct(onTimeOrders, totalOrders));
        out.put("refundRatePct", bdPct(refunds, grossGmv));
        out.put("uniqueCustomers", uniqueCustomers);
        out.put("repeatCustomers", repeatCount);
        out.put("repeatRatePct", pct(repeatCount, uniqueCustomers));
        out.put("nightCustomers", nightCustomers);
        out.put("nightRepeatCustomers", repeatNightCustomers);
        out.put("nightRepeatRatePct", pct(repeatNightCustomers, nightCustomers));
        out.put("contributionMargin", marginSummary.get("totalContributionMargin"));
        out.put("contributionMarginPerOrder", marginSummary.get("marginPerOrder"));
        out.put("nightContributionMargin", marginSummary.get("nightContributionMargin"));
        out.put("dayContributionMargin", marginSummary.get("dayContributionMargin"));
        out.put("nightMarginPerOrder", marginSummary.get("nightMarginPerOrder"));
        out.put("dayMarginPerOrder", marginSummary.get("dayMarginPerOrder"));
        out.put("storeNightFixedCost", marginSummary.get("storeNightCost"));
        return out;
    }

    public List<Map<String, Object>> getWeeklyPerformance(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "orders:weekly", key, () -> computeWeeklyPerformance(filter));
    }

    private List<Map<String, Object>> computeWeeklyPerformance(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, false, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT
                o.week_number AS weekNumber,
                MIN(o.operating_date) AS weekStart,
                MAX(o.operating_date) AS weekEnd,
                MAX(o.is_post_launch) AS isPostLaunch,
                COUNT(*) AS totalOrders,
                COALESCE(SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END), 0) AS nightOrders,
                COALESCE(SUM(CASE WHEN o.is_night = 0 THEN 1 ELSE 0 END), 0) AS dayOrders,
                ROUND(COALESCE(SUM(o.gmv), 0), 2) AS grossGmv,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                ROUND(COALESCE(SUM(o.gmv), 0) - COALESCE(SUM(r.refund_amount), 0), 2) AS netGmv,
                ROUND(COALESCE(SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee), 0), 2) AS netRevenue,
                ROUND(COALESCE(AVG(o.gmv), 0), 2) AS aov,
                ROUND(100.0 * COALESCE(SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END), 0) / NULLIF(COUNT(*), 0), 2) AS onTimePct,
                ROUND(100.0 * COALESCE(SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END), 0) / NULLIF(COUNT(*), 0), 2) AS nightSharePct
            FROM orders o
            CROSS JOIN (SELECT gross_margin_on_goods FROM packaging_costs WHERE config_key = 'default') cfg
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + """
            GROUP BY o.week_number
            ORDER BY o.week_number ASC
        """, params.toArray());

        // Enrich with accurate Week-over-Week % changes from consecutive weeks
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> cur = rows.get(i);
            if (i == 0) {
                cur.put("ordersWowPct", null);
                cur.put("netGmvWowPct", null);
                cur.put("nightOrdersWowPct", null);
            } else {
                Map<String, Object> prev = rows.get(i - 1);
                cur.put("ordersWowPct", wowPct(toLong(cur.get("totalOrders")), toLong(prev.get("totalOrders"))));
                cur.put("netGmvWowPct", wowBdPct(toBd(cur.get("netGmv")), toBd(prev.get("netGmv"))));
                long prevNight = toLong(prev.get("nightOrders"));
                cur.put("nightOrdersWowPct", prevNight > 0 ? wowPct(toLong(cur.get("nightOrders")), prevNight) : null);
            }
        }
        return rows;
    }

    public List<Map<String, Object>> getHourlyPerformance(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "orders:hourly", key, () -> computeHourlyPerformance(filter));
    }

    private List<Map<String, Object>> computeHourlyPerformance(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        return jdbc.queryForList("""
            SELECT
                o.order_hour AS hour,
                o.hour_band AS hourBand,
                MAX(o.is_night) AS isNight,
                COUNT(*) AS orders,
                ROUND(SUM(o.gmv), 2) AS grossGmv,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                ROUND(AVG(o.gmv), 2) AS aov,
                ROUND(100.0 * SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS onTimePct,
                ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / NULLIF(SUM(o.gmv), 0), 2) AS refundRatePct,
                ROUND(AVG(o.delivered_minutes), 2) AS avgDeliveredMinutes,
                MAX(o.promised_minutes) AS promisedMinutes,
                MAX(rc.rider_cost_per_order) AS riderCostPerOrder
            FROM orders o
            LEFT JOIN refunds r ON r.order_id = o.order_id
            JOIN rider_costs rc ON rc.hour = o.order_hour
        """ + expJoin + where + """
            GROUP BY o.order_hour, o.hour_band
            ORDER BY o.order_hour ASC
        """, params.toArray());
    }

    public Map<String, Object> getNightVsDay(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "orders:nightVsDay", key, () -> computeNightVsDay(filter));
    }

    private Map<String, Object> computeNightVsDay(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT
                CASE WHEN o.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
                o.is_night AS isNight,
                COUNT(*) AS orders,
                COUNT(DISTINCT o.customer_id) AS uniqueCustomers,
                ROUND(SUM(o.gmv), 2) AS grossGmv,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS netGmv,
                ROUND(SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee), 2) AS netRevenue,
                ROUND(SUM(o.discount), 2) AS discounts,
                ROUND(SUM(o.delivery_fee), 2) AS deliveryFees,
                ROUND(AVG(o.gmv), 2) AS aov,
                ROUND(AVG(o.discount), 2) AS avgDiscount,
                ROUND(AVG(o.delivery_fee), 2) AS avgDeliveryFee,
                ROUND(AVG(o.delivered_minutes), 2) AS avgDeliveredMinutes,
                MAX(o.promised_minutes) AS promisedMinutes,
                ROUND(100.0 * SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS onTimePct,
                ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / NULLIF(SUM(o.gmv), 0), 2) AS refundRatePct,
                COUNT(r.refund_id) AS refundCount,
                ROUND(100.0 * COUNT(r.refund_id) / COUNT(*), 2) AS refundOrderRatePct,
                SUM(CASE WHEN o.promo_code IS NOT NULL THEN 1 ELSE 0 END) AS promoOrders,
                ROUND(100.0 * SUM(CASE WHEN o.promo_code IS NOT NULL THEN 1 ELSE 0 END) / COUNT(*), 2) AS promoUsagePct
            FROM orders o
            CROSS JOIN (SELECT gross_margin_on_goods FROM packaging_costs WHERE config_key = 'default') cfg
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + """
            GROUP BY o.is_night
            ORDER BY o.is_night DESC
        """, params.toArray());

        // Repeat rate per segment (NIGHT vs DAY)
        List<Map<String, Object>> repeatRows = jdbc.queryForList("""
            SELECT isNight,
                   COUNT(*) AS buyers,
                   SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) AS repeatBuyers,
                   ROUND(100.0 * SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2) AS repeatRatePct
            FROM (
                SELECT o.is_night AS isNight, o.customer_id, COUNT(*) AS cnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.is_night, o.customer_id) t GROUP BY isNight", params.toArray());
        Map<Long, Map<String, Object>> repeatBySeg = new HashMap<>();
        for (Map<String, Object> rr : repeatRows) {
            repeatBySeg.put(toLong(rr.get("isNight")), rr);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("segments", rows);
        long total = rows.stream().mapToLong(r -> toLong(r.get("orders"))).sum();
        out.put("totalOrders", total);
        for (Map<String, Object> r : rows) {
            r.put("orderSharePct", pct(toLong(r.get("orders")), total));
            Map<String, Object> rep = repeatBySeg.getOrDefault(toLong(r.get("isNight")), Map.of());
            r.put("repeatBuyers", toLong(rep.get("repeatBuyers")));
            r.put("repeatRatePct", rep.getOrDefault("repeatRatePct", 0.0));
        }
        return out;
    }

    public Map<String, Object> getOrdersSummary() {
        return AnalyticsCacheService.cached(analyticsCache, "orders:summary", "all", this::computeOrdersSummary);
    }

    private Map<String, Object> computeOrdersSummary() {
        return jdbc.queryForMap("""
            SELECT
                COUNT(*) AS totalCleanedOrders,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' THEN 1 ELSE 0 END), 0) AS deliveredOrders,
                COALESCE(SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END), 0) AS cancelledOrders,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 0 THEN 1 ELSE 0 END), 0) AS preLaunchDelivered,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 1 THEN 1 ELSE 0 END), 0) AS postLaunchDelivered,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 1 THEN 1 ELSE 0 END), 0) AS postLaunchNight,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 0 THEN 1 ELSE 0 END), 0) AS postLaunchDay,
                MIN(CASE WHEN status = 'DELIVERED' THEN created_at_ist END) AS minOrderDateIst,
                MAX(CASE WHEN status = 'DELIVERED' THEN created_at_ist END) AS maxOrderDateIst
            FROM orders
        """);
    }

    public Map<String, Object> getOrdersPage(AnalyticsFilter filter, int page, int size, String search) {
        String key = (filter == null ? "DEFAULT" : filter.cacheKey()) + "|p=" + page + "|s=" + size + "|q=" + (search == null ? "" : search.trim());
        return AnalyticsCacheService.cached(analyticsCache, "orders:page", key, () -> computeOrdersPage(filter, page, size, search));
    }

    private Map<String, Object> computeOrdersPage(AnalyticsFilter filter, int page, int size, String search) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        int offset = safePage * safeSize;

        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, false, true, where, params);
        if (search != null && !search.isBlank()) {
            where.append(" AND (o.order_id LIKE ? OR o.customer_id LIKE ? OR o.store_id LIKE ?) ");
            String like = "%" + search.trim() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }

        String countSql = "SELECT COUNT(*) FROM orders o LEFT JOIN experiment_assignments ea ON ea.customer_id = o.customer_id " + where;
        Long total = jdbc.queryForObject(countSql, Long.class, params.toArray());
        long totalElements = total == null ? 0 : total;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        List<Map<String, Object>> content = jdbc.queryForList("""
            SELECT
                o.order_id AS orderId,
                o.customer_id AS customerId,
                ea.experiment_group AS experimentGroup,
                o.store_id AS storeId,
                o.rider_id AS riderId,
                o.city,
                o.created_at_ist AS createdAtIst,
                o.source_system AS sourceSystem,
                o.was_utc AS wasUtc,
                o.status,
                o.gmv,
                o.discount,
                o.delivery_fee AS deliveryFee,
                o.promo_code AS promoCode,
                o.promised_minutes AS promisedMinutes,
                o.delivered_minutes AS deliveredMinutes,
                o.is_night AS isNight,
                o.is_on_time AS isOnTime,
                o.hour_band AS hourBand,
                o.week_number AS weekNumber,
                COALESCE(r.refund_amount, 0) AS refundAmount
            FROM orders o
            LEFT JOIN experiment_assignments ea ON ea.customer_id = o.customer_id
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + where + " ORDER BY o.created_at_ist DESC LIMIT ? OFFSET ?", dataParams.toArray());

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("content", content);
        resp.put("page", safePage);
        resp.put("size", safeSize);
        resp.put("totalElements", totalElements);
        resp.put("totalPages", (int) Math.ceil((double) totalElements / safeSize));
        return resp;
    }

    static long toLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Boolean b) return b ? 1L : 0L;
        if (v instanceof Number n) return n.longValue();
        String s = v.toString().trim();
        if ("true".equalsIgnoreCase(s)) return 1L;
        if ("false".equalsIgnoreCase(s)) return 0L;
        return Long.parseLong(s);
    }

    static BigDecimal toBd(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal b) return b;
        return new BigDecimal(v.toString());
    }

    static BigDecimal round2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    static double pct(long num, long den) {
        if (den == 0) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / den).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    static double bdPct(BigDecimal num, BigDecimal den) {
        if (den == null || den.compareTo(BigDecimal.ZERO) == 0) return 0.0;
        return num.multiply(BigDecimal.valueOf(100)).divide(den, 2, RoundingMode.HALF_UP).doubleValue();
    }

    private static Double wowPct(long cur, long prev) {
        if (prev <= 0) return null;
        return BigDecimal.valueOf((cur - prev) * 100.0 / prev).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static Double wowBdPct(BigDecimal cur, BigDecimal prev) {
        if (prev == null || prev.compareTo(BigDecimal.ZERO) <= 0) return null;
        return cur.subtract(prev).multiply(BigDecimal.valueOf(100)).divide(prev, 2, RoundingMode.HALF_UP).doubleValue();
    }
}
