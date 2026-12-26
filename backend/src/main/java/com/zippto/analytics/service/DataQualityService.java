package com.zippto.analytics.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class DataQualityService {

    private final JdbcTemplate jdbc;
    private final DatasetImportService importService;
    private final DatasetPersistenceService persistenceService;
    private final ObjectMapper objectMapper;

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

    public Map<String, Object> getSummary() {
        Map<String, Object> status = importService.getLatestStatus();
        Map<String, Object> out = new LinkedHashMap<>(status);

        // Live DB row counts for reconciliation verification
        out.put("dbCustomers", count("SELECT COUNT(*) FROM customers"));
        out.put("dbStores", count("SELECT COUNT(*) FROM stores"));
        out.put("dbNightEnabledStores", count("SELECT COUNT(*) FROM stores WHERE night_enabled = 1"));
        out.put("dbRiders", count("SELECT COUNT(*) FROM riders"));
        out.put("dbOrdersTotal", count("SELECT COUNT(*) FROM orders"));
        out.put("dbDeliveredOrders", count("SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED'"));
        out.put("dbPreLaunchDelivered", count("SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED' AND is_post_launch = 0"));
        out.put("dbPostLaunchDelivered", count("SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED' AND is_post_launch = 1"));
        out.put("dbPostLaunchNightDelivered", count("SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 1"));
        out.put("dbPostLaunchDayDelivered", count("SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 0"));
        out.put("dbCancelledOrders", count("SELECT COUNT(*) FROM orders WHERE status = 'CANCELLED'"));
        out.put("dbRefunds", count("SELECT COUNT(*) FROM refunds"));
        out.put("dbStoreNightCostRows", count("SELECT COUNT(*) FROM store_night_costs"));
        out.put("dbZeroOrderStoreNights", count("SELECT COUNT(*) FROM store_night_costs WHERE order_count = 0"));

        // Raw vs clean city comparison
        List<Map<String, Object>> cityCorrections = jdbc.queryForList("""
            SELECT raw_city AS rawCity, city AS canonicalCity, COUNT(*) AS orderCount
            FROM orders
            WHERE raw_city <> city
            GROUP BY raw_city, city
            ORDER BY orderCount DESC
        """);
        out.put("cityVariantBreakdown", cityCorrections);

        // UTC vs IST breakdown in cleaned orders
        List<Map<String, Object>> srcBreakdown = jdbc.queryForList("""
            SELECT source_system AS sourceSystem, was_utc AS wasUtc, COUNT(*) AS rowCount
            FROM orders
            GROUP BY source_system, was_utc
        """);
        out.put("sourceSystemBreakdown", srcBreakdown);
        out.put("storageDiagnostics", persistenceService.inspectStorageSnapshot());

        return out;
    }

    public List<Map<String, Object>> getIssues() {
        List<Map<String, Object>> logs = getCleaningLog();
        return logs.stream().filter(l -> !"RAW_ORDERS_LOADED".equals(l.get("issueType"))).toList();
    }

    public List<Map<String, Object>> getCleaningLog() {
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
