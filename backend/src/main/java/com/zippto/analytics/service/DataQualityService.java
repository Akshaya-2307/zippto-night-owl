package com.zippto.analytics.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
public class DataQualityService {

    private final JdbcTemplate jdbc;
    private final DatasetImportService importService;
    private final DatasetPersistenceService persistenceService;
    private final ObjectMapper objectMapper;
    private AnalyticsCacheService analyticsCache;

    public DataQualityService(
        JdbcTemplate jdbc,
        DatasetImportService importService,
        DatasetPersistenceService persistenceService,
        ObjectMapper objectMapper
    ) {
        this.jdbc = jdbc;
        this.importService = importService;
        this.persistenceService = persistenceService;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public Map<String, Object> getSummary() {
        if (importService != null && importService.isRunning()) {
            return computeSummary();
        }
        return AnalyticsCacheService.cached(analyticsCache, "dq:summary", "latest", this::computeSummary);
    }

    private Map<String, Object> computeSummary() {
        CompletableFuture<Map<String, Object>> statusFut = CompletableFuture.supplyAsync(importService::getLatestStatus);
        // Consolidate all 7 orders counts into 1 conditional scan + dim counts + breakdowns in parallel
        CompletableFuture<Map<String, Object>> orderAggFut = CompletableFuture.supplyAsync(() -> jdbc.queryForMap("""
            SELECT
                COUNT(*) AS dbOrdersTotal,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' THEN 1 ELSE 0 END), 0) AS dbDeliveredOrders,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 0 THEN 1 ELSE 0 END), 0) AS dbPreLaunchDelivered,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 1 THEN 1 ELSE 0 END), 0) AS dbPostLaunchDelivered,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 1 THEN 1 ELSE 0 END), 0) AS dbPostLaunchNightDelivered,
                COALESCE(SUM(CASE WHEN status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 0 THEN 1 ELSE 0 END), 0) AS dbPostLaunchDayDelivered,
                COALESCE(SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END), 0) AS dbCancelledOrders
            FROM orders
        """));
        CompletableFuture<Map<String, Object>> dimAggFut = CompletableFuture.supplyAsync(() -> jdbc.queryForMap("""
            SELECT
                (SELECT COUNT(*) FROM customers) AS dbCustomers,
                (SELECT COUNT(*) FROM stores) AS dbStores,
                (SELECT COUNT(*) FROM stores WHERE night_enabled = 1) AS dbNightEnabledStores,
                (SELECT COUNT(*) FROM riders) AS dbRiders,
                (SELECT COUNT(*) FROM refunds) AS dbRefunds,
                (SELECT COUNT(*) FROM store_night_costs) AS dbStoreNightCostRows,
                (SELECT COUNT(*) FROM store_night_costs WHERE order_count = 0) AS dbZeroOrderStoreNights
        """));
        CompletableFuture<List<Map<String, Object>>> cityFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT raw_city AS rawCity, city AS canonicalCity, COUNT(*) AS orderCount
            FROM orders
            WHERE raw_city <> city
            GROUP BY raw_city, city
            ORDER BY orderCount DESC
        """));
        CompletableFuture<List<Map<String, Object>>> srcFut = CompletableFuture.supplyAsync(() -> jdbc.queryForList("""
            SELECT source_system AS sourceSystem, was_utc AS wasUtc, COUNT(*) AS rowCount
            FROM orders
            GROUP BY source_system, was_utc
        """));
        CompletableFuture<Map<String, Object>> storageFut = CompletableFuture.supplyAsync(persistenceService::inspectStorageSnapshot);

        Map<String, Object> out = new LinkedHashMap<>(statusFut.join());
        Map<String, Object> orderAgg = orderAggFut.join();
        Map<String, Object> dimAgg = dimAggFut.join();
        out.put("dbCustomers", OrderAnalyticsService.toLong(dimAgg.get("dbCustomers")));
        out.put("dbStores", OrderAnalyticsService.toLong(dimAgg.get("dbStores")));
        out.put("dbNightEnabledStores", OrderAnalyticsService.toLong(dimAgg.get("dbNightEnabledStores")));
        out.put("dbRiders", OrderAnalyticsService.toLong(dimAgg.get("dbRiders")));
        out.put("dbOrdersTotal", OrderAnalyticsService.toLong(orderAgg.get("dbOrdersTotal")));
        out.put("dbDeliveredOrders", OrderAnalyticsService.toLong(orderAgg.get("dbDeliveredOrders")));
        out.put("dbPreLaunchDelivered", OrderAnalyticsService.toLong(orderAgg.get("dbPreLaunchDelivered")));
        out.put("dbPostLaunchDelivered", OrderAnalyticsService.toLong(orderAgg.get("dbPostLaunchDelivered")));
        out.put("dbPostLaunchNightDelivered", OrderAnalyticsService.toLong(orderAgg.get("dbPostLaunchNightDelivered")));
        out.put("dbPostLaunchDayDelivered", OrderAnalyticsService.toLong(orderAgg.get("dbPostLaunchDayDelivered")));
        out.put("dbCancelledOrders", OrderAnalyticsService.toLong(orderAgg.get("dbCancelledOrders")));
        out.put("dbRefunds", OrderAnalyticsService.toLong(dimAgg.get("dbRefunds")));
        out.put("dbStoreNightCostRows", OrderAnalyticsService.toLong(dimAgg.get("dbStoreNightCostRows")));
        out.put("dbZeroOrderStoreNights", OrderAnalyticsService.toLong(dimAgg.get("dbZeroOrderStoreNights")));
        out.put("cityVariantBreakdown", cityFut.join());
        out.put("sourceSystemBreakdown", srcFut.join());
        out.put("storageDiagnostics", storageFut.join());
        return out;
    }

    public List<Map<String, Object>> getIssues() {
        List<Map<String, Object>> logs = getCleaningLog();
        return logs.stream().filter(l -> !"RAW_ORDERS_LOADED".equals(l.get("issueType"))).toList();
    }

    public List<Map<String, Object>> getCleaningLog() {
        if (importService != null && importService.isRunning()) {
            return queryCleaningLog();
        }
        return AnalyticsCacheService.cached(analyticsCache, "dq:cleaningLog", "latest", this::queryCleaningLog);
    }

    private List<Map<String, Object>> queryCleaningLog() {
        return jdbc.query("""
            SELECT d.id, d.import_run_id, d.stage, d.issue_type, d.description,
                   d.records_affected, d.sample_details, d.logged_at
            FROM data_quality_logs d
            JOIN (
                SELECT run_id FROM import_runs ORDER BY started_at DESC LIMIT 1
            ) r ON r.run_id = d.import_run_id
            ORDER BY d.id ASC
        """, (rs, rowNum) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getLong("id"));
            m.put("importRunId", rs.getString("import_run_id"));
            m.put("stage", rs.getString("stage"));
            m.put("issueType", rs.getString("issue_type"));
            m.put("description", rs.getString("description"));
            m.put("recordsAffected", rs.getInt("records_affected"));
            String json = rs.getString("sample_details");
            try {
                m.put("sampleDetails", json != null ? objectMapper.readValue(json, Map.class) : Map.of());
            } catch (Exception e) {
                m.put("sampleDetails", json);
            }
            m.put("loggedAt", rs.getTimestamp("logged_at").toLocalDateTime().toString());
            return m;
        });
    }

    private int count(String sql) {
        Integer v = jdbc.queryForObject(sql, Integer.class);
        return v == null ? 0 : v;
    }
}
