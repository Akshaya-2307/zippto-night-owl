package com.zippto.analytics.controller;

import com.zippto.analytics.service.DatasetImportService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final JdbcTemplate jdbc;
    private final DatasetImportService importService;

    public HealthController(JdbcTemplate jdbc, DatasetImportService importService) {
        this.jdbc = jdbc;
        this.importService = importService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("service", "zippto-night-owl-analytics");

        try {
            Integer ok = jdbc.queryForObject("SELECT 1", Integer.class);
            Long deliveredOrders = jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE status = 'DELIVERED'", Long.class);
            Map<String, Object> importStatus = importService.getLatestStatus();

            body.put("status", ok != null && ok == 1 ? "UP" : "DEGRADED");
            body.put("database", "UP");
            body.put("deliveredOrdersLoaded", deliveredOrders == null ? 0L : deliveredOrders);
            body.put("datasetReady", deliveredOrders != null && deliveredOrders > 0);
            body.put("latestImportStatus", importStatus.get("status"));
            return ResponseEntity.ok(body);
        } catch (Exception ex) {
            body.put("status", "DOWN");
            body.put("database", "DOWN");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
        }
    }
}
