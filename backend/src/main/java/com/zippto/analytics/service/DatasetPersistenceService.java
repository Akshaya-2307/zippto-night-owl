package com.zippto.analytics.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.List;
import java.util.function.Consumer;

/**
 * Transactional persistence helper for atomic, low-heap streaming dataset replacement.
 * Runs inside a single database transaction only AFTER staged validation passes.
 * Uses transactional DELETE (not DDL TRUNCATE) so any failure rolls back cleanly
 * without leaving a partially replaced dataset.
 */
@Service
public class DatasetPersistenceService {

    public static final int BATCH_SIZE = 1000;
    private final JdbcTemplate jdbc;

    public DatasetPersistenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @FunctionalInterface
    public interface BatchWriter {
        void writeBatch(String sql, List<Object[]> rows);
    }

    @FunctionalInterface
    public interface StreamingPersistenceTask {
        void execute(BatchWriter writer, Consumer<AuditLogRow> auditWriter) throws Exception;
    }

    @Transactional(rollbackFor = Exception.class)
    public void executeAtomicReplacement(
        BigDecimal grossMargin,
        BigDecimal packagingCost,
        BigDecimal nightStoreCost,
        String costNotes,
        Consumer<String> progressCallback,
        StreamingPersistenceTask task
    ) throws Exception {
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

        task.execute(
            this::batchInsert,
            logRow -> jdbc.update(
                "INSERT INTO data_quality_logs (import_run_id, stage, issue_type, description, records_affected, sample_details) VALUES (?,?,?,?,?,?)",
                new Object[]{
                    logRow.importRunId(), logRow.stage(), logRow.issueType(),
                    logRow.description(), logRow.recordsAffected(), logRow.sampleDetailsJson()
                },
                new int[]{Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.INTEGER, Types.VARCHAR}
            )
        );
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
