package com.zippto.analytics.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.List;
import java.util.function.Consumer;

/**
 * Transactional persistence helper for atomic staged dataset replacement.
 * Runs only AFTER all files, headers, types, and foreign keys are validated.
 * Uses transactional DELETE (not DDL TRUNCATE) so any failure rolls back cleanly
 * without leaving a partially replaced dataset.
 */
@Service
public class DatasetPersistenceService {

    private static final int BATCH_SIZE = 2500;
    private final JdbcTemplate jdbc;

    public DatasetPersistenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(rollbackFor = Exception.class)
    public void replaceAllAnalyticsData(
        BigDecimal grossMargin,
        BigDecimal packagingCost,
        BigDecimal nightStoreCost,
        String costNotes,
        List<Object[]> riderCostRows,
        List<Object[]> storeRows,
        List<Object[]> riderRows,
        List<Object[]> customerRows,
        List<Object[]> experimentRows,
        List<Object[]> orderRows,
        List<Object[]> refundRows,
        List<Object[]> storeNightCostRows,
        List<AuditLogRow> auditLogs,
        Consumer<String> progressCallback
    ) {
        progressCallback.accept("Clearing previous analytics records inside transaction");
        jdbc.update("DELETE FROM refunds");
        jdbc.update("DELETE FROM store_night_costs");
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM experiment_assignments");
        jdbc.update("DELETE FROM customers");
        jdbc.update("DELETE FROM riders");
        jdbc.update("DELETE FROM stores");
        jdbc.update("DELETE FROM rider_costs");

        progressCallback.accept("Persisting promotions and cost sheet");
        jdbc.update("""
            INSERT INTO promotions (promo_code, description, discount_pct, max_discount_inr, applies_to)
            VALUES ('SAVE15', 'Daytime 15% off capped at INR 75', 15.00, 75.00, 'DAY'),
                   ('NIGHT15', 'Night Owl 15% off capped at INR 75', 15.00, 75.00, 'NIGHT')
            ON DUPLICATE KEY UPDATE
                description = VALUES(description),
                discount_pct = VALUES(discount_pct),
                max_discount_inr = VALUES(max_discount_inr),
                applies_to = VALUES(applies_to)
        """);

        jdbc.update("""
            INSERT INTO packaging_costs (config_key, gross_margin_on_goods, packaging_cost_per_order, night_store_cost_inr, notes)
            VALUES ('default', ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                gross_margin_on_goods = VALUES(gross_margin_on_goods),
                packaging_cost_per_order = VALUES(packaging_cost_per_order),
                night_store_cost_inr = VALUES(night_store_cost_inr),
                notes = VALUES(notes)
        """, grossMargin, packagingCost, nightStoreCost, costNotes);

        progressCallback.accept("Persisting dimensions (stores, riders, customers, experiment)");
        batchInsert("INSERT INTO rider_costs (hour, rider_cost_per_order) VALUES (?, ?)", riderCostRows);
        batchInsert("INSERT INTO stores (store_id, city, night_enabled) VALUES (?, ?, ?)", storeRows);
        batchInsert("INSERT INTO riders (rider_id, city) VALUES (?, ?)", riderRows);
        batchInsert("INSERT INTO customers (customer_id, city, signup_date) VALUES (?, ?, ?)", customerRows);
        batchInsert("INSERT INTO experiment_assignments (customer_id, experiment_group, assigned_at) VALUES (?, ?, ?)", experimentRows);

        progressCallback.accept("Persisting cleaned orders");
        batchInsert("""
            INSERT INTO orders (
                order_id, customer_id, store_id, rider_id, city, raw_city,
                created_at_ist, original_created_at, source_system, was_utc,
                status, gmv, discount, delivery_fee, promo_code,
                promised_minutes, delivered_minutes, operating_date, order_hour,
                hour_band, week_number, is_night, is_post_launch, is_on_time
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """, orderRows);

        progressCallback.accept("Persisting refunds & store-night fixed cost grid");
        batchInsert(
            "INSERT INTO refunds (refund_id, order_id, refunded_at_ist, source_system, was_utc, refund_amount, is_full_refund) VALUES (?, ?, ?, ?, ?, ?, ?)",
            refundRows
        );
        batchInsert(
            "INSERT INTO store_night_costs (store_id, operating_date, city, night_cost_inr, order_count) VALUES (?, ?, ?, ?, ?)",
            storeNightCostRows
        );

        for (AuditLogRow logRow : auditLogs) {
            jdbc.update(
                "INSERT INTO data_quality_logs (import_run_id, stage, issue_type, description, records_affected, sample_details) VALUES (?,?,?,?,?,?)",
                new Object[]{
                    logRow.importRunId(), logRow.stage(), logRow.issueType(),
                    logRow.description(), logRow.recordsAffected(), logRow.sampleDetailsJson()
                },
                new int[]{Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.INTEGER, Types.VARCHAR}
            );
        }
    }

    private void batchInsert(String sql, List<Object[]> rows) {
        if (rows == null || rows.isEmpty()) return;
        for (int i = 0; i < rows.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, rows.size());
            jdbc.batchUpdate(sql, rows.subList(i, end));
        }
    }

    public record AuditLogRow(
        String importRunId,
        String stage,
        String issueType,
        String description,
        int recordsAffected,
        String sampleDetailsJson
    ) {}
}
