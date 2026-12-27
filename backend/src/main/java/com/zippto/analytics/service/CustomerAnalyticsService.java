package com.zippto.analytics.service;

import com.zippto.analytics.analytics.SqlFilterBuilder;
import com.zippto.analytics.dto.AnalyticsFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
public class CustomerAnalyticsService {

    private final JdbcTemplate jdbc;
    private AnalyticsCacheService analyticsCache;

    public CustomerAnalyticsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getRepeatRate(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cust:repeat", key, () -> computeRepeatRate(filter));
    }

    private Map<String, Object> computeRepeatRate(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", filter, true, true, where, params);
        String expJoin = (filter != null && filter.hasExperimentGroup())
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        CompletableFuture<Map<String, Object>> rowFut = CompletableFuture.supplyAsync(() -> jdbc.queryForMap("""
            SELECT
                COUNT(*) AS activeCustomers,
                COALESCE(SUM(CASE WHEN orderCnt >= 2 THEN 1 ELSE 0 END), 0) AS repeatCustomers,
                COALESCE(ROUND(100.0 * SUM(CASE WHEN orderCnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2), 0) AS repeatRatePct,
                COALESCE(ROUND(AVG(orderCnt), 2), 0) AS avgOrdersPerActiveCustomer
            FROM (
                SELECT o.customer_id, COUNT(*) AS orderCnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.customer_id) t", params.toArray()));

        String custWhere = (filter != null && filter.hasCity()) ? " WHERE c.city = ? " : "";
        Object[] custParams = (filter != null && filter.hasCity()) ? new Object[]{filter.city()} : new Object[]{};
        CompletableFuture<Long> totFut = CompletableFuture.supplyAsync(() ->
            jdbc.queryForObject("SELECT COUNT(*) FROM customers c" + custWhere, Long.class, custParams));

        Map<String, Object> out = new LinkedHashMap<>(rowFut.join());
        Long totalCusts = totFut.join();
        out.put("totalCustomers", totalCusts == null ? 0L : totalCusts);
        return out;
    }

    public Map<String, Object> getNightRepeatRate(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cust:nightRepeat", key, () -> computeNightRepeatRate(filter));
    }

    private Map<String, Object> computeNightRepeatRate(AnalyticsFilter filter) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        AnalyticsFilter nf = filter == null
            ? AnalyticsFilter.of(null, null, null, null, null, "NIGHT", null, null, "POST_LAUNCH")
            : new AnalyticsFilter(filter.city(), filter.startDate(), filter.endDate(), filter.week(),
                filter.hourBand(), "NIGHT", filter.experimentGroup(), filter.storeId(),
                filter.period() == null ? "POST_LAUNCH" : filter.period());
        SqlFilterBuilder.appendOrderFilters("o", nf, true, true, where, params);
        String expJoin = nf.hasExperimentGroup()
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        Map<String, Object> overall = jdbc.queryForMap("""
            SELECT
                COUNT(*) AS nightCustomers,
                COALESCE(SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END), 0) AS repeatNightCustomers,
                COALESCE(ROUND(100.0 * SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2), 0) AS nightRepeatRatePct,
                COALESCE(ROUND(AVG(cnt), 2), 0) AS avgNightOrdersPerBuyer
            FROM (
                SELECT o.customer_id, COUNT(*) AS cnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.customer_id) t", params.toArray());

        List<Map<String, Object>> byCity = jdbc.queryForList("""
            SELECT
                city,
                COUNT(*) AS nightCustomers,
                COALESCE(SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END), 0) AS repeatNightCustomers,
                COALESCE(ROUND(100.0 * SUM(CASE WHEN cnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2), 0) AS nightRepeatRatePct
            FROM (
                SELECT o.city, o.customer_id, COUNT(*) AS cnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.city, o.customer_id) t GROUP BY city ORDER BY nightRepeatRatePct DESC", params.toArray());

        Map<String, Object> out = new LinkedHashMap<>(overall);
        out.put("byCity", byCity);
        return out;
    }

    public Map<String, Object> getCustomerBehavior(AnalyticsFilter filter) {
        String key = filter == null ? "DEFAULT" : filter.cacheKey();
        return AnalyticsCacheService.cached(analyticsCache, "cust:behavior", key, () -> computeCustomerBehavior(filter));
    }

    private Map<String, Object> computeCustomerBehavior(AnalyticsFilter filter) {
        AnalyticsFilter baseFilter = filter == null
            ? AnalyticsFilter.of(null, null, null, null, null, null, null, null, "POST_LAUNCH")
            : new AnalyticsFilter(filter.city(), filter.startDate(), filter.endDate(), filter.week(),
                null, null, filter.experimentGroup(), filter.storeId(),
                filter.period() == null ? "POST_LAUNCH" : filter.period());

        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        SqlFilterBuilder.appendOrderFilters("o", baseFilter, true, true, where, params);
        String expJoin = baseFilter.hasExperimentGroup()
            ? " JOIN experiment_assignments ea ON ea.customer_id = o.customer_id "
            : "";

        CompletableFuture<Map<String, Object>> overlapFut = CompletableFuture.supplyAsync(() -> jdbc.queryForMap("""
            SELECT
                COUNT(*) AS totalActiveCustomers,
                COALESCE(SUM(CASE WHEN nightCnt > 0 AND dayCnt = 0 THEN 1 ELSE 0 END), 0) AS nightOnlyCustomers,
                COALESCE(SUM(CASE WHEN nightCnt = 0 AND dayCnt > 0 THEN 1 ELSE 0 END), 0) AS dayOnlyCustomers,
                COALESCE(SUM(CASE WHEN nightCnt > 0 AND dayCnt > 0 THEN 1 ELSE 0 END), 0) AS bothNightAndDayCustomers,
                COALESCE(ROUND(100.0 * SUM(CASE WHEN nightCnt > 0 AND dayCnt > 0 THEN 1 ELSE 0 END)
                    / NULLIF(SUM(CASE WHEN nightCnt > 0 THEN 1 ELSE 0 END), 0), 2), 0) AS pctNightBuyersAlsoOrderingDay
            FROM (
                SELECT o.customer_id,
                       SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightCnt,
                       SUM(CASE WHEN o.is_night = 0 THEN 1 ELSE 0 END) AS dayCnt
                FROM orders o
        """ + expJoin + where + " GROUP BY o.customer_id) t", params.toArray()));

        CompletableFuture<List<Map<String, Object>>> segFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            WITH post_seg AS (
                SELECT
                    o.customer_id,
                    SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS postNight,
                    SUM(CASE WHEN o.is_night = 0 THEN 1 ELSE 0 END) AS postDay,
                    SUM(o.gmv) AS postGmv,
                    SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee) AS postNetRev,
                    SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee - rc.rider_cost_per_order - cfg.packaging_cost_per_order) AS postVarCm
                FROM orders o
                CROSS JOIN (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default') cfg
                JOIN rider_costs rc ON rc.hour = o.order_hour
        """ + expJoin + where + """
                GROUP BY o.customer_id
            ),
            pre_ord AS (
                SELECT o.customer_id, COUNT(*) AS preOrders, SUM(o.gmv) AS preGmv
                FROM orders o
                WHERE o.status = 'DELIVERED' AND o.is_post_launch = 0
                GROUP BY o.customer_id
            )
            SELECT
                CASE
                    WHEN p.postNight > 0 AND p.postDay > 0 THEN 'Both Night & Day'
                    WHEN p.postNight > 0 THEN 'Night Only'
                    ELSE 'Day Only'
                END AS customerSegment,
                COUNT(*) AS customers,
                SUM(p.postDay + p.postNight) AS totalOrders,
                ROUND(SUM(p.postGmv), 2) AS totalGmv,
                ROUND(SUM(p.postNetRev), 2) AS totalNetRevenue,
                ROUND(SUM(p.postVarCm), 2) AS totalVarMargin,
                ROUND(SUM(p.postVarCm) / NULLIF(COUNT(*), 0), 2) AS varMarginPerUser,
                ROUND(SUM(p.postVarCm) / NULLIF(SUM(p.postDay + p.postNight), 0), 2) AS varMarginPerOrder,
                ROUND(AVG(COALESCE(pr.preOrders, 0)), 2) AS avgPreLaunchOrders,
                ROUND(AVG(p.postDay), 2) AS avgPostLaunchDayOrders,
                ROUND(AVG(p.postNight), 2) AS avgPostLaunchNightOrders,
                ROUND(AVG(p.postGmv), 2) AS avgPostLaunchGmv
            FROM post_seg p
            LEFT JOIN pre_ord pr ON pr.customer_id = p.customer_id
            GROUP BY customerSegment
            ORDER BY totalVarMargin DESC
        """, params.toArray()));

        CompletableFuture<List<Map<String, Object>>> freqFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT
                CASE
                    WHEN cnt = 1 THEN '1 order'
                    WHEN cnt = 2 THEN '2 orders'
                    WHEN cnt = 3 THEN '3 orders'
                    WHEN cnt BETWEEN 4 AND 5 THEN '4-5 orders'
                    ELSE '6+ orders'
                END AS frequencyBucket,
                COUNT(*) AS customers,
                SUM(cnt) AS totalOrders
            FROM (
                SELECT o.customer_id, COUNT(*) AS cnt
                FROM orders o
        """ + expJoin + where + """
                AND o.is_night = 1
                GROUP BY o.customer_id
            ) t
            GROUP BY frequencyBucket
            ORDER BY MIN(cnt) ASC
        """, params.toArray()));

        CompletableFuture<List<Map<String, Object>>> cohortFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            WITH first_night AS (
                SELECT o.customer_id, MIN(o.week_number) AS cohortWeek
                FROM orders o
        """ + expJoin + where + """
                AND o.is_night = 1
                GROUP BY o.customer_id
            ),
            activity AS (
                SELECT f.cohortWeek, o.week_number AS activeWeek, COUNT(DISTINCT o.customer_id) AS activeUsers
                FROM first_night f
                JOIN orders o ON o.customer_id = f.customer_id
                WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1 AND o.is_night = 1
                GROUP BY f.cohortWeek, o.week_number
            ),
            cohort_size AS (
                SELECT cohortWeek, COUNT(*) AS cohortUsers FROM first_night GROUP BY cohortWeek
            )
            SELECT
                a.cohortWeek,
                cs.cohortUsers,
                a.activeWeek,
                (a.activeWeek - a.cohortWeek) AS weeksSinceFirst,
                a.activeUsers,
                ROUND(100.0 * a.activeUsers / cs.cohortUsers, 2) AS retentionPct
            FROM activity a
            JOIN cohort_size cs ON cs.cohortWeek = a.cohortWeek
            ORDER BY a.cohortWeek, a.activeWeek
        """, params.toArray()));

        // Weekly customer behavior trends (active buyers, night buyers, repeat buyers in week)
        CompletableFuture<List<Map<String, Object>>> weeklyFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT
                o.week_number AS weekNumber,
                COUNT(DISTINCT o.customer_id) AS activeCustomers,
                COUNT(DISTINCT CASE WHEN o.is_night = 1 THEN o.customer_id END) AS nightCustomers,
                COUNT(DISTINCT CASE WHEN o.is_night = 0 THEN o.customer_id END) AS dayCustomers,
                COUNT(*) AS totalOrders,
                ROUND(COUNT(*) / NULLIF(COUNT(DISTINCT o.customer_id), 0), 2) AS ordersPerActiveCustomer
            FROM orders o
        """ + expJoin + where + " GROUP BY o.week_number ORDER BY o.week_number ASC", params.toArray()));

        // City-level customer performance summary
        CompletableFuture<List<Map<String, Object>>> cityFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            WITH cust_tot AS (
                SELECT city, COUNT(*) AS registeredCustomers
                FROM customers
                GROUP BY city
            ),
            cust_ord AS (
                SELECT
                    o.city,
                    o.customer_id,
                    COUNT(*) AS ordCnt,
                    SUM(CASE WHEN o.is_night = 1 THEN 1 ELSE 0 END) AS nightCnt,
                    SUM(o.gmv) AS gmv
                FROM orders o
        """ + expJoin + where + """
                GROUP BY o.city, o.customer_id
            )
            SELECT
                co.city,
                COALESCE(MAX(ct.registeredCustomers), 0) AS registeredCustomers,
                COUNT(*) AS activeCustomers,
                SUM(CASE WHEN co.ordCnt >= 2 THEN 1 ELSE 0 END) AS repeatCustomers,
                ROUND(100.0 * SUM(CASE WHEN co.ordCnt >= 2 THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2) AS repeatRatePct,
                SUM(CASE WHEN co.nightCnt > 0 THEN 1 ELSE 0 END) AS nightCustomers,
                SUM(CASE WHEN co.nightCnt >= 2 THEN 1 ELSE 0 END) AS nightRepeatCustomers,
                ROUND(100.0 * SUM(CASE WHEN co.nightCnt >= 2 THEN 1 ELSE 0 END)
                    / NULLIF(SUM(CASE WHEN co.nightCnt > 0 THEN 1 ELSE 0 END), 0), 2) AS nightRepeatRatePct,
                ROUND(AVG(co.ordCnt), 2) AS avgOrdersPerCustomer,
                ROUND(AVG(co.gmv), 2) AS avgCustomerGmv
            FROM cust_ord co
            LEFT JOIN cust_tot ct ON ct.city = co.city
            GROUP BY co.city
            ORDER BY activeCustomers DESC
        """, params.toArray()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("overlap", overlapFut.join());
        out.put("segmentBehavior", segFut.join());
        out.put("nightFrequencyDistribution", freqFut.join());
        out.put("weeklyNightCohorts", cohortFut.join());
        out.put("weeklyCustomerTrends", weeklyFut.join());
        out.put("cityCustomerPerformance", cityFut.join());
        return out;
    }
}
