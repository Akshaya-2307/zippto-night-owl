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

/**
 * Unit economics & contribution margin engine using exact cost_sheet.json formula:
 *   Net Revenue = gross_margin_on_goods * (GMV - discount) + delivery_fee
 *   Contribution Margin = Net Revenue - rider_cost - packaging_cost - store_night_cost
 *
 * ALL store-nights in store_night_costs (even 0-order store-nights) are included.
 * For hour-band breakdowns, store-night fixed cost is allocated equally across the
 * 4 night operating hours (INR 575/store-hour) so totals reconcile exactly.
 */
@Service
public class ContributionMarginService {

    private final JdbcTemplate jdbc;
    private AnalyticsCacheService analyticsCache;

    public ContributionMarginService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, BigDecimal> getCostConfig() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT gross_margin_on_goods, packaging_cost_per_order, night_store_cost_inr
            FROM packaging_costs WHERE config_key = 'default'
        """);
        if (rows.isEmpty()) {
            return Map.of(
                "grossMargin", new BigDecimal("0.22"),
                "packagingCost", new BigDecimal("7.00"),
                "nightStoreCost", new BigDecimal("2300.00")
            );
        }
        Map<String, Object> r = rows.get(0);
        return Map.of(
            "grossMargin", OrderAnalyticsService.toBd(r.get("gross_margin_on_goods")),
            "packagingCost", OrderAnalyticsService.toBd(r.get("packaging_cost_per_order")),
            "nightStoreCost", OrderAnalyticsService.toBd(r.get("night_store_cost_inr"))
        );
    }

    public Map<String, Object> getContributionMarginSummary(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cm:summary", key, () -> computeContributionMarginSummary(filter));
    }

    private Map<String, Object> computeContributionMarginSummary(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        CompletableFuture<BigDecimal> fixedFut = CompletableFuture.supplyAsync(() -> computeStoreNightFixedCost(filter));
        CompletableFuture<List<Map<String, Object>>> segFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT
                o.is_night AS isNight,
                CASE WHEN o.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
                COUNT(*) AS orders,
                ROUND(COALESCE(SUM(o.gmv), 0), 2) AS gmv,
                ROUND(COALESCE(SUM(o.discount), 0), 2) AS discounts,
                ROUND(COALESCE(SUM(o.delivery_fee), 0), 2) AS deliveryFees,
                ROUND(COALESCE(SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee), 0), 2) AS netRevenue,
                ROUND(COALESCE(SUM(rc.rider_cost_per_order), 0), 2) AS riderCost,
                ROUND(COALESCE(SUM(cfg.packaging_cost_per_order), 0), 2) AS packagingCost,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                COALESCE(SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END), 0) AS onTimeOrders
            FROM orders o
            CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
            JOIN rider_costs rc ON rc.hour = o.order_hour
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + " GROUP BY o.is_night ORDER BY o.is_night DESC", params.toArray()));

        BigDecimal storeNightCost = fixedFut.join();
        List<Map<String, Object>> segRows = segFut.join();

        long totalOrders = 0;
        long totalOnTime = 0;
        BigDecimal totalGmv = BigDecimal.ZERO;
        BigDecimal totalRefunds = BigDecimal.ZERO;
        BigDecimal totalDiscounts = BigDecimal.ZERO;
        BigDecimal totalFees = BigDecimal.ZERO;
        BigDecimal totalNetRev = BigDecimal.ZERO;
        BigDecimal totalRider = BigDecimal.ZERO;
        BigDecimal totalPkg = BigDecimal.ZERO;
        BigDecimal totalMargin = BigDecimal.ZERO;
        BigDecimal nightMarginPerOrder = BigDecimal.ZERO;
        BigDecimal dayMarginPerOrder = BigDecimal.ZERO;
        BigDecimal nightTotalMargin = BigDecimal.ZERO;
        BigDecimal dayTotalMargin = BigDecimal.ZERO;
        boolean hasNightSeg = false;

        List<Map<String, Object>> segments = new ArrayList<>();
        for (Map<String, Object> row : segRows) {
            boolean isNight = OrderAnalyticsService.toLong(row.get("isNight")) == 1;
            long orders = OrderAnalyticsService.toLong(row.get("orders"));
            long onTimeOrders = OrderAnalyticsService.toLong(row.get("onTimeOrders"));
            BigDecimal gmv = OrderAnalyticsService.toBd(row.get("gmv"));
            BigDecimal refunds = OrderAnalyticsService.toBd(row.get("refunds"));
            BigDecimal discounts = OrderAnalyticsService.toBd(row.get("discounts"));
            BigDecimal fees = OrderAnalyticsService.toBd(row.get("deliveryFees"));
            BigDecimal netRev = OrderAnalyticsService.toBd(row.get("netRevenue"));
            BigDecimal rider = OrderAnalyticsService.toBd(row.get("riderCost"));
            BigDecimal pkg = OrderAnalyticsService.toBd(row.get("packagingCost"));
            BigDecimal fixed = isNight ? storeNightCost : BigDecimal.ZERO;
            BigDecimal cm = netRev.subtract(rider).subtract(pkg).subtract(fixed);
            BigDecimal cmPerOrder = orders > 0 ? cm.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            BigDecimal cmPreFixedPerOrder = orders > 0 ? netRev.subtract(rider).subtract(pkg).divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;

            Map<String, Object> s = new LinkedHashMap<>();
            s.put("segment", isNight ? "NIGHT" : "DAY");
            s.put("orders", orders);
            s.put("onTimeOrders", onTimeOrders);
            s.put("gmv", round2(gmv));
            s.put("discounts", round2(discounts));
            s.put("deliveryFees", round2(fees));
            s.put("netRevenue", round2(netRev));
            s.put("riderCost", round2(rider));
            s.put("packagingCost", round2(pkg));
            s.put("storeNightCost", round2(fixed));
            s.put("contributionMargin", round2(cm));
            s.put("marginPerOrder", cmPerOrder);
            s.put("marginBeforeFixedPerOrder", cmPreFixedPerOrder);
            s.put("refunds", round2(refunds));
            s.put("isProfitable", cm.compareTo(BigDecimal.ZERO) > 0);
            segments.add(s);

            totalOrders += orders;
            totalOnTime += onTimeOrders;
            totalGmv = totalGmv.add(gmv);
            totalRefunds = totalRefunds.add(refunds);
            totalDiscounts = totalDiscounts.add(discounts);
            totalFees = totalFees.add(fees);
            totalNetRev = totalNetRev.add(netRev);
            totalRider = totalRider.add(rider);
            totalPkg = totalPkg.add(pkg);
            totalMargin = totalMargin.add(cm);
            if (isNight) {
                hasNightSeg = true;
                nightMarginPerOrder = cmPerOrder;
                nightTotalMargin = cm;
            } else {
                dayMarginPerOrder = cmPerOrder;
                dayTotalMargin = cm;
            }
        }

        // If store-night fixed cost exists even with 0 night orders (and filter isn't DAY-only), reflect it
        if (!hasNightSeg && storeNightCost.compareTo(BigDecimal.ZERO) > 0 && (filter == null || !"DAY".equalsIgnoreCase(filter.nightDay()))) {
            nightTotalMargin = storeNightCost.negate();
            totalMargin = totalMargin.subtract(storeNightCost);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("segments", segments);
        out.put("totalOrders", totalOrders);
        out.put("totalOnTimeOrders", totalOnTime);
        out.put("totalGmv", round2(totalGmv));
        out.put("totalRefunds", round2(totalRefunds));
        out.put("totalDiscounts", round2(totalDiscounts));
        out.put("totalDeliveryFees", round2(totalFees));
        out.put("totalNetRevenue", round2(totalNetRev));
        out.put("totalRiderCost", round2(totalRider));
        out.put("totalPackagingCost", round2(totalPkg));
        out.put("storeNightCost", round2(storeNightCost));
        out.put("totalContributionMargin", round2(totalMargin));
        out.put("marginPerOrder", totalOrders > 0 ? totalMargin.divide(BigDecimal.valueOf(totalOrders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
        out.put("nightContributionMargin", round2(nightTotalMargin));
        out.put("dayContributionMargin", round2(dayTotalMargin));
        out.put("nightMarginPerOrder", nightMarginPerOrder);
        out.put("dayMarginPerOrder", dayMarginPerOrder);
        out.put("allocationMethod", "Each night-enabled store incurs INR 2,300/night (00:00-04:00 IST) from launch (2026-09-28), including any zero-order store-nights. For hour bands, fixed cost is allocated equally (INR 575/store-hour). For experiment-group slices, fixed cost is pro-rated by that group's share of night orders.");
        out.put("formula", "Net Revenue = 22% * (GMV - Discount) + Delivery Fee; Contribution Margin = Net Revenue - Rider Cost - Packaging Cost - Night Store Cost");
        return out;
    }

    public List<Map<String, Object>> getMarginByCity(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cm:byCity", key, () -> computeMarginByCity(filter));
    }

    private List<Map<String, Object>> computeMarginByCity(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        CompletableFuture<List<Map<String, Object>>> rowsFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT
                o.city,
                COUNT(*) AS orders,
                SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightOrders,
                SUM(CASE WHEN o.is_night = 0 THEN 1 ELSE 0 END) AS dayOrders,
                ROUND(SUM(o.gmv), 2) AS gmv,
                ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
                ROUND(SUM(o.discount), 2) AS discounts,
                ROUND(SUM(o.delivery_fee), 2) AS deliveryFees,
                ROUND(SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee), 2) AS netRevenue,
                ROUND(SUM(rc.rider_cost_per_order), 2) AS riderCost,
                ROUND(SUM(cfg.packaging_cost_per_order), 2) AS packagingCost,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee ELSE 0 END), 2) AS nightNetRevenue,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN rc.rider_cost_per_order ELSE 0 END), 2) AS nightRiderCost,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN cfg.packaging_cost_per_order ELSE 0 END), 2) AS nightPackagingCost,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN o.gmv ELSE 0 END), 2) AS nightGmv,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN o.discount ELSE 0 END), 2) AS nightDiscounts,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN o.delivery_fee ELSE 0 END), 2) AS nightDeliveryFees,
                ROUND(SUM(CASE WHEN o.is_night = 0 THEN cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee ELSE 0 END), 2) AS dayNetRevenue,
                ROUND(SUM(CASE WHEN o.is_night = 0 THEN rc.rider_cost_per_order ELSE 0 END), 2) AS dayRiderCost,
                ROUND(SUM(CASE WHEN o.is_night = 0 THEN cfg.packaging_cost_per_order ELSE 0 END), 2) AS dayPackagingCost,
                ROUND(100.0 * SUM(CASE WHEN o.is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS onTimePct,
                ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / NULLIF(SUM(o.gmv), 0), 2) AS refundRatePct
            FROM orders o
            CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
            JOIN rider_costs rc ON rc.hour = o.order_hour
            LEFT JOIN refunds r ON r.order_id = o.order_id
        """ + expJoin + where + " GROUP BY o.city ORDER BY gmv DESC", params.toArray()));

        CompletableFuture<List<Map<String, Object>>> repFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT city,
                   COUNT(*) AS uniqueCustomers,
                   SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) AS repeatCustomers,
                   ROUND(100.0 * SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2) AS repeatRatePct
            FROM (
                SELECT o.city, o.customer_id, COUNT(*) AS cnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.city, o.customer_id) t GROUP BY city", params.toArray()));

        CompletableFuture<Map<String, BigDecimal>> fixedFut = CompletableFuture.supplyAsync(() -> getStoreNightCostByCity(filter));

        List<Map<String, Object>> rows = rowsFut.join();
        List<Map<String, Object>> repeatRows = repFut.join();

        Map<String, Map<String, Object>> repeatByCity = new HashMap<>();
        for (Map<String, Object> rr : repeatRows) {
            repeatByCity.put((String) rr.get("city"), rr);
        }

        Map<String, BigDecimal> cityFixed = fixedFut.join();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String city = (String) r.get("city");
            long orders = OrderAnalyticsService.toLong(r.get("orders"));
            long nightOrders = OrderAnalyticsService.toLong(r.get("nightOrders"));
            long dayOrders = OrderAnalyticsService.toLong(r.get("dayOrders"));
            BigDecimal gmv = OrderAnalyticsService.toBd(r.get("gmv"));
            BigDecimal refunds = OrderAnalyticsService.toBd(r.get("refunds"));
            BigDecimal netRev = OrderAnalyticsService.toBd(r.get("netRevenue"));
            BigDecimal rider = OrderAnalyticsService.toBd(r.get("riderCost"));
            BigDecimal pkg = OrderAnalyticsService.toBd(r.get("packagingCost"));
            BigDecimal fixed = cityFixed.getOrDefault(city, BigDecimal.ZERO);

            BigDecimal totalCm = netRev.subtract(rider).subtract(pkg).subtract(fixed);
            BigDecimal nightCm = OrderAnalyticsService.toBd(r.get("nightNetRevenue"))
                .subtract(OrderAnalyticsService.toBd(r.get("nightRiderCost")))
                .subtract(OrderAnalyticsService.toBd(r.get("nightPackagingCost")))
                .subtract(fixed);
            BigDecimal dayCm = OrderAnalyticsService.toBd(r.get("dayNetRevenue"))
                .subtract(OrderAnalyticsService.toBd(r.get("dayRiderCost")))
                .subtract(OrderAnalyticsService.toBd(r.get("dayPackagingCost")));

            Map<String, Object> rep = repeatByCity.getOrDefault(city, Map.of());

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("city", city);
            m.put("orders", orders);
            m.put("nightOrders", nightOrders);
            m.put("dayOrders", dayOrders);
            m.put("nightOrderSharePct", OrderAnalyticsService.pct(nightOrders, orders));
            m.put("grossGmv", round2(gmv));
            m.put("refunds", round2(refunds));
            m.put("refundRatePct", r.get("refundRatePct"));
            m.put("netGmv", round2(gmv.subtract(refunds)));
            m.put("discounts", round2(OrderAnalyticsService.toBd(r.get("discounts"))));
            m.put("deliveryFees", round2(OrderAnalyticsService.toBd(r.get("deliveryFees"))));
            m.put("netRevenue", round2(netRev));
            m.put("riderCost", round2(rider));
            m.put("packagingCost", round2(pkg));
            m.put("storeNightCost", round2(fixed));
            m.put("contributionMargin", round2(totalCm));
            m.put("marginPerOrder", orders > 0 ? totalCm.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            m.put("nightGmv", round2(OrderAnalyticsService.toBd(r.get("nightGmv"))));
            m.put("nightNetRevenue", round2(OrderAnalyticsService.toBd(r.get("nightNetRevenue"))));
            m.put("nightRiderCost", round2(OrderAnalyticsService.toBd(r.get("nightRiderCost"))));
            m.put("nightPackagingCost", round2(OrderAnalyticsService.toBd(r.get("nightPackagingCost"))));
            m.put("nightContributionMargin", round2(nightCm));
            m.put("nightMarginPerOrder", nightOrders > 0 ? nightCm.divide(BigDecimal.valueOf(nightOrders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            m.put("dayContributionMargin", round2(dayCm));
            m.put("dayMarginPerOrder", dayOrders > 0 ? dayCm.divide(BigDecimal.valueOf(dayOrders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            m.put("onTimePct", r.get("onTimePct"));
            m.put("uniqueCustomers", OrderAnalyticsService.toLong(rep.get("uniqueCustomers")));
            m.put("repeatCustomers", OrderAnalyticsService.toLong(rep.get("repeatCustomers")));
            m.put("repeatRatePct", rep.getOrDefault("repeatRatePct", 0.0));
            result.add(m);
        }
        result.sort(Comparator.comparing(m -> OrderAnalyticsService.toBd(m.get("netGmv")), Comparator.reverseOrder()));
        for (int i = 0; i < result.size(); i++) result.get(i).put("rank", i + 1);
        return result;
    }

    public Map<String, Object> getMarginByHour(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cm:byHour", key, () -> computeMarginByHour(filter));
    }

    private Map<String, Object> computeMarginByHour(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        BigDecimal totalNightFixed = computeStoreNightFixedCost(filterWithoutHourBand(filter));
        BigDecimal perNightHourFixed = totalNightFixed.divide(BigDecimal.valueOf(4), 2, RoundingMode.HALF_UP);

        List<Map<String, Object>> hourlyRows = jdbc.queryForList("""
            SELECT
                o.order_hour AS hour,
                o.hour_band AS hourBand,
                MAX(o.is_night) AS isNight,
                COUNT(*) AS orders,
                ROUND(SUM(o.gmv), 2) AS gmv,
                ROUND(SUM(o.discount), 2) AS discounts,
                ROUND(SUM(o.delivery_fee), 2) AS deliveryFees,
                ROUND(SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee), 2) AS netRevenue,
                ROUND(SUM(rc.rider_cost_per_order), 2) AS riderCost,
                ROUND(SUM(cfg.packaging_cost_per_order), 2) AS packagingCost
            FROM orders o
            CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
            JOIN rider_costs rc ON rc.hour = o.order_hour
        """ + expJoin + where + " GROUP BY o.order_hour, o.hour_band ORDER BY o.order_hour ASC", params.toArray());

        List<Map<String, Object>> hours = new ArrayList<>();
        Map<String, Map<String, Object>> bandMap = new LinkedHashMap<>();
        for (String b : List.of("00:00-01:00", "01:00-02:00", "02:00-03:00", "03:00-04:00", "DAY")) {
            Map<String, Object> bm = new LinkedHashMap<>();
            bm.put("hourBand", b);
            bm.put("isNight", !"DAY".equals(b));
            bm.put("orders", 0L);
            bm.put("gmv", BigDecimal.ZERO);
            bm.put("discounts", BigDecimal.ZERO);
            bm.put("deliveryFees", BigDecimal.ZERO);
            bm.put("netRevenue", BigDecimal.ZERO);
            bm.put("riderCost", BigDecimal.ZERO);
            bm.put("packagingCost", BigDecimal.ZERO);
            bm.put("storeNightCost", !"DAY".equals(b) ? perNightHourFixed : BigDecimal.ZERO);
            bandMap.put(b, bm);
        }

        for (Map<String, Object> r : hourlyRows) {
            boolean isNight = OrderAnalyticsService.toLong(r.get("isNight")) == 1;
            long orders = OrderAnalyticsService.toLong(r.get("orders"));
            BigDecimal netRev = OrderAnalyticsService.toBd(r.get("netRevenue"));
            BigDecimal rider = OrderAnalyticsService.toBd(r.get("riderCost"));
            BigDecimal pkg = OrderAnalyticsService.toBd(r.get("packagingCost"));
            BigDecimal fixed = isNight ? perNightHourFixed : BigDecimal.ZERO;
            BigDecimal cm = netRev.subtract(rider).subtract(pkg).subtract(fixed);

            Map<String, Object> h = new LinkedHashMap<>(r);
            h.put("storeNightCost", fixed);
            h.put("contributionMargin", round2(cm));
            h.put("marginPerOrder", orders > 0 ? cm.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            hours.add(h);

            String band = (String) r.get("hourBand");
            Map<String, Object> bm = bandMap.get(band);
            if (bm != null) {
                bm.put("orders", (long) bm.get("orders") + orders);
                bm.put("gmv", ((BigDecimal) bm.get("gmv")).add(OrderAnalyticsService.toBd(r.get("gmv"))));
                bm.put("discounts", ((BigDecimal) bm.get("discounts")).add(OrderAnalyticsService.toBd(r.get("discounts"))));
                bm.put("deliveryFees", ((BigDecimal) bm.get("deliveryFees")).add(OrderAnalyticsService.toBd(r.get("deliveryFees"))));
                bm.put("netRevenue", ((BigDecimal) bm.get("netRevenue")).add(netRev));
                bm.put("riderCost", ((BigDecimal) bm.get("riderCost")).add(rider));
                bm.put("packagingCost", ((BigDecimal) bm.get("packagingCost")).add(pkg));
            }
        }

        List<Map<String, Object>> bands = new ArrayList<>();
        for (Map<String, Object> bm : bandMap.values()) {
            long orders = (long) bm.get("orders");
            if (orders == 0 && filter != null && filter.hasHourBand() && !bm.get("hourBand").equals(filter.hourBand())) {
                continue;
            }
            BigDecimal netRev = (BigDecimal) bm.get("netRevenue");
            BigDecimal rider = (BigDecimal) bm.get("riderCost");
            BigDecimal pkg = (BigDecimal) bm.get("packagingCost");
            BigDecimal fixed = (boolean) bm.get("isNight") ? perNightHourFixed : BigDecimal.ZERO;
            BigDecimal cm = netRev.subtract(rider).subtract(pkg).subtract(fixed);
            bm.put("storeNightCost", fixed);
            bm.put("contributionMargin", round2(cm));
            bm.put("marginPerOrder", orders > 0 ? cm.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            bands.add(bm);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byHour", hours);
        out.put("byHourBand", bands);
        return out;
    }

    public List<Map<String, Object>> getMarginByStore(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cm:byStore", key, () -> computeMarginByStore(filter));
    }

    private List<Map<String, Object>> computeMarginByStore(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT
                o.store_id AS storeId,
                o.city,
                MAX(s.night_enabled) AS nightEnabled,
                COUNT(*) AS orders,
                SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightOrders,
                ROUND(SUM(o.gmv), 2) AS gmv,
                ROUND(SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee), 2) AS netRevenue,
                ROUND(SUM(rc.rider_cost_per_order), 2) AS riderCost,
                ROUND(SUM(cfg.packaging_cost_per_order), 2) AS packagingCost,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee ELSE 0 END), 2) AS nightNetRevenue,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN rc.rider_cost_per_order ELSE 0 END), 2) AS nightRiderCost,
                ROUND(SUM(CASE WHEN o.is_night = 1 THEN cfg.packaging_cost_per_order ELSE 0 END), 2) AS nightPackagingCost
            FROM orders o
            JOIN stores s ON s.store_id = o.store_id
            CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
            JOIN rider_costs rc ON rc.hour = o.order_hour
        """ + expJoin + where + " GROUP BY o.store_id, o.city ORDER BY o.city, o.store_id", params.toArray());

        Map<String, BigDecimal> storeFixed = getStoreNightCostByStore(filter);
        for (Map<String, Object> r : rows) {
            String sid = (String) r.get("storeId");
            boolean nightEnabled = OrderAnalyticsService.toLong(r.get("nightEnabled")) == 1;
            long nightOrders = OrderAnalyticsService.toLong(r.get("nightOrders"));
            long orders = OrderAnalyticsService.toLong(r.get("orders"));
            BigDecimal fixed = nightEnabled ? storeFixed.getOrDefault(sid, BigDecimal.ZERO) : BigDecimal.ZERO;
            BigDecimal cm = OrderAnalyticsService.toBd(r.get("netRevenue"))
                .subtract(OrderAnalyticsService.toBd(r.get("riderCost")))
                .subtract(OrderAnalyticsService.toBd(r.get("packagingCost")))
                .subtract(fixed);
            BigDecimal nightCm = OrderAnalyticsService.toBd(r.get("nightNetRevenue"))
                .subtract(OrderAnalyticsService.toBd(r.get("nightRiderCost")))
                .subtract(OrderAnalyticsService.toBd(r.get("nightPackagingCost")))
                .subtract(fixed);
            r.put("storeNightCost", round2(fixed));
            r.put("contributionMargin", round2(cm));
            r.put("marginPerOrder", orders > 0 ? cm.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            r.put("nightContributionMargin", round2(nightCm));
            r.put("nightMarginPerOrder", nightOrders > 0 ? nightCm.divide(BigDecimal.valueOf(nightOrders), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
        }
        return rows;
    }

    public Map<String, Object> simulateWhatIf(
        double riderCostChangePct,
        double deliveryFeeInr,
        double discountPctChange,
        double nightVolumeChangePct,
        double storeCostChangePct,
        String city
    ) {
        AnalyticsFilter f = AnalyticsFilter.of(city, null, null, null, null, "NIGHT", null, null, "POST_LAUNCH");
        Map<String, Object> baseline = getContributionMarginSummary(f);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> segs = (List<Map<String, Object>>) baseline.get("segments");
        if (segs.isEmpty()) {
            return Map.of("error", "No night order data available for simulation.");
        }
        Map<String, Object> night = segs.get(0);
        Map<String, BigDecimal> cfg = getCostConfig();
        double gmRate = cfg.get("grossMargin").doubleValue();

        long baseOrders = OrderAnalyticsService.toLong(night.get("orders"));
        double baseGmv = OrderAnalyticsService.toBd(night.get("gmv")).doubleValue();
        double baseDiscounts = OrderAnalyticsService.toBd(night.get("discounts")).doubleValue();
        double baseFees = OrderAnalyticsService.toBd(night.get("deliveryFees")).doubleValue();
        double baseRider = OrderAnalyticsService.toBd(night.get("riderCost")).doubleValue();
        double basePkg = OrderAnalyticsService.toBd(night.get("packagingCost")).doubleValue();
        double baseFixed = OrderAnalyticsService.toBd(night.get("storeNightCost")).doubleValue();
        double baseCm = OrderAnalyticsService.toBd(night.get("contributionMargin")).doubleValue();

        double volMult = 1.0 + nightVolumeChangePct / 100.0;
        double riderMult = 1.0 + riderCostChangePct / 100.0;
        double storeMult = 1.0 + storeCostChangePct / 100.0;
        double discMult = Math.max(0.0, 1.0 + discountPctChange / 100.0);

        double simOrders = baseOrders * volMult;
        double simGmv = baseGmv * volMult;
        double simDiscounts = baseDiscounts * volMult * discMult;
        double simFees = simOrders * deliveryFeeInr;
        double simNetRev = gmRate * (simGmv - simDiscounts) + simFees;
        double simRider = baseRider * volMult * riderMult;
        double simPkg = basePkg * volMult;
        double simFixed = baseFixed * storeMult;
        double simCm = simNetRev - simRider - simPkg - simFixed;
        double simCmPerOrder = simOrders > 0 ? simCm / simOrders : 0.0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", "SIMULATION (NOT ACTUAL OBSERVED RESULTS)");
        out.put("city", city == null || city.isBlank() ? "ALL" : city);
        out.put("baseline", Map.of(
            "orders", baseOrders,
            "netRevenue", round2(BigDecimal.valueOf(OrderAnalyticsService.toBd(night.get("netRevenue")).doubleValue())),
            "riderCost", round2(BigDecimal.valueOf(baseRider)),
            "packagingCost", round2(BigDecimal.valueOf(basePkg)),
            "storeNightCost", round2(BigDecimal.valueOf(baseFixed)),
            "contributionMargin", round2(BigDecimal.valueOf(baseCm)),
            "marginPerOrder", round2(BigDecimal.valueOf(baseOrders > 0 ? baseCm / baseOrders : 0)),
            "avgDeliveryFee", round2(BigDecimal.valueOf(baseOrders > 0 ? baseFees / baseOrders : 0))
        ));
        out.put("simulated", Map.of(
            "orders", Math.round(simOrders),
            "netRevenue", round2(BigDecimal.valueOf(simNetRev)),
            "riderCost", round2(BigDecimal.valueOf(simRider)),
            "packagingCost", round2(BigDecimal.valueOf(simPkg)),
            "storeNightCost", round2(BigDecimal.valueOf(simFixed)),
            "contributionMargin", round2(BigDecimal.valueOf(simCm)),
            "marginPerOrder", round2(BigDecimal.valueOf(simCmPerOrder)),
            "isProfitable", simCm > 0
        ));
        out.put("deltaContributionMargin", round2(BigDecimal.valueOf(simCm - baseCm)));
        out.put("deltaMarginPerOrder", round2(BigDecimal.valueOf(simCmPerOrder - (baseOrders > 0 ? baseCm / baseOrders : 0))));
        return out;
    }

    BigDecimal computeStoreNightFixedCost(AnalyticsFilter filter) {
        if (filter != null && "DAY".equalsIgnoreCase(filter.nightDay())) {
            return BigDecimal.ZERO;
        }
        if (filter != null && "PRE_LAUNCH".equalsIgnoreCase(filter.period())) {
            return BigDecimal.ZERO;
        }
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        if (filter != null) {
            if (filter.hasCity()) { where.append(" AND city = ? "); params.add(filter.city()); }
            if (filter.hasStore()) { where.append(" AND store_id = ? "); params.add(filter.storeId()); }
            if (filter.startDate() != null) { where.append(" AND operating_date >= ? "); params.add(java.sql.Date.valueOf(filter.startDate())); }
            if (filter.endDate() != null) { where.append(" AND operating_date <= ? "); params.add(java.sql.Date.valueOf(filter.endDate())); }
            if (filter.hasWeek()) {
                where.append(" AND (FLOOR(DATEDIFF(operating_date, '2026-08-03') / 7) + 1) = ? ");
                params.add(filter.week());
            }
        }
        BigDecimal baseCost = jdbc.queryForObject("SELECT COALESCE(SUM(night_cost_inr), 0) FROM store_night_costs " + where, BigDecimal.class, params.toArray());
        if (baseCost == null) baseCost = BigDecimal.ZERO;

        if (filter != null && filter.hasHourBand()) {
            if ("DAY".equalsIgnoreCase(filter.hourBand())) return BigDecimal.ZERO;
            baseCost = baseCost.divide(BigDecimal.valueOf(4), 2, RoundingMode.HALF_UP);
        }

        // Pro-rate store-night fixed cost when filtered to an experiment group (since stores serve both groups simultaneously)
        if (filter != null && filter.hasExperimentGroup()) {
            long groupNight = countNightOrdersForExp(filter, true);
            long totalNight = countNightOrdersForExp(filter, false);
            if (totalNight > 0) {
                baseCost = baseCost.multiply(BigDecimal.valueOf(groupNight))
                    .divide(BigDecimal.valueOf(totalNight), 2, RoundingMode.HALF_UP);
            } else {
                baseCost = BigDecimal.ZERO;
            }
        }
        return baseCost;
    }

    private long countNightOrdersForExp(AnalyticsFilter filter, boolean withExp) {
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM orders o ");
        if (withExp) sql.append(" JOIN experiment_assignments ea ON ea.customer_id = o.customer_id ");
        sql.append(" WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1 AND o.is_night = 1 ");
        if (filter.hasCity()) { sql.append(" AND o.city = ? "); params.add(filter.city()); }
        if (filter.hasStore()) { sql.append(" AND o.store_id = ? "); params.add(filter.storeId()); }
        if (filter.startDate() != null) { sql.append(" AND o.operating_date >= ? "); params.add(java.sql.Date.valueOf(filter.startDate())); }
        if (filter.endDate() != null) { sql.append(" AND o.operating_date <= ? "); params.add(java.sql.Date.valueOf(filter.endDate())); }
        if (filter.hasWeek()) { sql.append(" AND o.week_number = ? "); params.add(filter.week()); }
        if (withExp) { sql.append(" AND ea.experiment_group = ? "); params.add(filter.experimentGroup()); }
        Long v = jdbc.queryForObject(sql.toString(), Long.class, params.toArray());
        return v == null ? 0L : v;
    }

    private Map<String, BigDecimal> getStoreNightCostByCity(AnalyticsFilter filter) {
        Map<String, BigDecimal> out = new HashMap<>();
        List<String> cities = jdbc.queryForList("SELECT DISTINCT city FROM stores", String.class);
        for (String c : cities) {
            if (filter != null && filter.hasCity() && !c.equalsIgnoreCase(filter.city())) continue;
            AnalyticsFilter cf = new AnalyticsFilter(
                c,
                filter == null ? null : filter.startDate(),
                filter == null ? null : filter.endDate(),
                filter == null ? null : filter.week(),
                filter == null ? null : filter.hourBand(),
                filter == null ? null : filter.nightDay(),
                filter == null ? null : filter.experimentGroup(),
                filter == null ? null : filter.storeId(),
                filter == null ? null : filter.period()
            );
            out.put(c, computeStoreNightFixedCost(cf));
        }
        return out;
    }

    private Map<String, BigDecimal> getStoreNightCostByStore(AnalyticsFilter filter) {
        Map<String, BigDecimal> out = new HashMap<>();
        if (filter != null && ("DAY".equalsIgnoreCase(filter.nightDay()) || "PRE_LAUNCH".equalsIgnoreCase(filter.period()))) {
            return out;
        }
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        if (filter != null) {
            if (filter.hasCity()) { where.append(" AND city = ? "); params.add(filter.city()); }
            if (filter.hasStore()) { where.append(" AND store_id = ? "); params.add(filter.storeId()); }
            if (filter.startDate() != null) { where.append(" AND operating_date >= ? "); params.add(java.sql.Date.valueOf(filter.startDate())); }
            if (filter.endDate() != null) { where.append(" AND operating_date <= ? "); params.add(java.sql.Date.valueOf(filter.endDate())); }
            if (filter.hasWeek()) {
                where.append(" AND (FLOOR(DATEDIFF(operating_date, '2026-08-03') / 7) + 1) = ? ");
                params.add(filter.week());
            }
        }

        double expRatio = 1.0;
        if (filter != null && filter.hasExperimentGroup()) {
            long groupNight = countNightOrdersForExp(filter, true);
            long totalNight = countNightOrdersForExp(filter, false);
            expRatio = totalNight > 0 ? (double) groupNight / totalNight : 0.0;
        }
        final double finalRatio = expRatio;

        jdbc.query("SELECT store_id, COALESCE(SUM(night_cost_inr), 0) AS cost FROM store_night_costs " + where + " GROUP BY store_id",
            rs -> {
                BigDecimal c = rs.getBigDecimal("cost");
                if (filter != null && filter.hasHourBand() && !"DAY".equalsIgnoreCase(filter.hourBand())) {
                    c = c.divide(BigDecimal.valueOf(4), 2, RoundingMode.HALF_UP);
                }
                if (filter != null && filter.hasExperimentGroup()) {
                    c = c.multiply(BigDecimal.valueOf(finalRatio)).setScale(2, RoundingMode.HALF_UP);
                }
                out.put(rs.getString("store_id"), c);
            }, params.toArray());
        return out;
    }

    private AnalyticsFilter filterWithoutHourBand(AnalyticsFilter f) {
        if (f == null) return null;
        return new AnalyticsFilter(f.city(), f.startDate(), f.endDate(), f.week(), null, f.nightDay(), f.experimentGroup(), f.storeId(), f.period());
    }

    private static BigDecimal round2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
