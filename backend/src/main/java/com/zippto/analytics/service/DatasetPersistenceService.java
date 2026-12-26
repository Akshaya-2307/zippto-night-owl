package com.zippto.analytics.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.util.*;
import java.util.function.Consumer;

/**
 * Transactional persistence helper for atomic, low-heap streaming dataset replacement.
 * Runs inside a single database transaction only AFTER staged validation passes.
 * Uses transactional DELETE (not DDL TRUNCATE) so any failure rolls back cleanly
 * without leaving a partially replaced dataset or duplicate records.
 */
@Service
public class DatasetPersistenceService {

    public static final int BATCH_SIZE = 500;

    public static final int[] ORDERS_SQL_TYPES = new int[]{
        Types.VARCHAR,   // order_id
        Types.VARCHAR,   // customer_id
        Types.VARCHAR,   // store_id
        Types.VARCHAR,   // rider_id
        Types.VARCHAR,   // city
        Types.VARCHAR,   // raw_city
        Types.TIMESTAMP, // created_at_ist
        Types.VARCHAR,   // original_created_at
        Types.VARCHAR,   // source_system
        Types.TINYINT,   // was_utc
        Types.VARCHAR,   // status
        Types.DECIMAL,   // gmv
        Types.DECIMAL,   // discount
        Types.DECIMAL,   // delivery_fee
        Types.VARCHAR,   // promo_code
        Types.SMALLINT,  // promised_minutes
        Types.DECIMAL,   // delivered_minutes
        Types.DATE,      // operating_date
        Types.TINYINT,   // order_hour
        Types.VARCHAR,   // hour_band
        Types.TINYINT,   // week_number
        Types.TINYINT,   // is_night
        Types.TINYINT,   // is_post_launch
        Types.TINYINT    // is_on_time
    };

    private final JdbcTemplate jdbc;

    public DatasetPersistenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public interface BatchWriter {
        void writeBatch(String sql, List<Object[]> rows);

        default void writeBatch(String sql, List<Object[]> rows, int[] argTypes) {
            writeBatch(sql, rows);
        }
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
        deleteIfPopulated("refunds");
        deleteIfPopulated("store_night_costs");
        deleteIfPopulated("orders");
        deleteIfPopulated("experiment_assignments");
        deleteIfPopulated("customers");
        deleteIfPopulated("riders");
        deleteIfPopulated("stores");
        deleteIfPopulated("rider_costs");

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

        BatchWriter writer = new BatchWriter() {
            @Override
            public void writeBatch(String sql, List<Object[]> rows) {
                batchInsert(sql, rows, null);
            }

            @Override
            public void writeBatch(String sql, List<Object[]> rows, int[] argTypes) {
                batchInsert(sql, rows, argTypes);
            }
        };

        task.execute(
            writer,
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

    private void deleteIfPopulated(String tableName) {
        Integer exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM " + tableName + " LIMIT 1)", Integer.class);
        if (exists != null && exists == 1) {
            jdbc.update("DELETE FROM " + tableName);
        }
    }

    private void batchInsert(String sql, List<Object[]> rows, int[] argTypes) {
        if (rows == null || rows.isEmpty()) return;
        for (int i = 0; i < rows.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, rows.size());
            List<Object[]> chunk = rows.subList(i, end);
            if (argTypes != null) {
                jdbc.batchUpdate(sql, chunk, argTypes);
            } else {
                jdbc.batchUpdate(sql, chunk);
            }
        }
    }

    /**
     * Reads live MySQL table sizes and InnoDB configuration from information_schema.
     * Gracefully returns empty diagnostics on non-MySQL/test connections.
     */
    public Map<String, Object> inspectStorageSnapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> tables = jdbc.queryForList("""
                SELECT TABLE_NAME AS tableName,
                       ENGINE AS engine,
                       ROW_FORMAT AS rowFormat,
                       TABLE_ROWS AS approxRows,
                       ROUND(DATA_LENGTH / 1048576, 2) AS dataMb,
                       ROUND(INDEX_LENGTH / 1048576, 2) AS indexMb,
                       ROUND(DATA_FREE / 1048576, 2) AS freeMb,
                       ROUND((DATA_LENGTH + INDEX_LENGTH) / 1048576, 2) AS allocatedMb
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE()
                ORDER BY (DATA_LENGTH + INDEX_LENGTH) DESC
            """);

            BigDecimal totalData = BigDecimal.ZERO;
            BigDecimal totalIndex = BigDecimal.ZERO;
            BigDecimal totalFree = BigDecimal.ZERO;
            BigDecimal ordersData = BigDecimal.ZERO;
            BigDecimal ordersIndex = BigDecimal.ZERO;
            BigDecimal ordersFree = BigDecimal.ZERO;
            String ordersRowFormat = "Dynamic";
            String ordersEngine = "InnoDB";

            for (Map<String, Object> row : tables) {
                BigDecimal d = toDecimal(row.get("dataMb"));
                BigDecimal idx = toDecimal(row.get("indexMb"));
                BigDecimal f = toDecimal(row.get("freeMb"));
                totalData = totalData.add(d);
                totalIndex = totalIndex.add(idx);
                totalFree = totalFree.add(f);
                if ("orders".equalsIgnoreCase(String.valueOf(row.get("tableName")))) {
                    ordersData = d;
                    ordersIndex = idx;
                    ordersFree = f;
                    ordersRowFormat = String.valueOf(row.get("rowFormat"));
                    ordersEngine = String.valueOf(row.get("engine"));
                }
            }

            String innodbFilePerTable = "UNKNOWN";
            try {
                innodbFilePerTable = jdbc.queryForObject("SELECT @@innodb_file_per_table", String.class);
                innodbFilePerTable = "1".equals(innodbFilePerTable) || "ON".equalsIgnoreCase(innodbFilePerTable) ? "ON" : innodbFilePerTable;
            } catch (Exception ignored) {}

            out.put("available", true);
            out.put("totalDataMb", totalData.setScale(2, RoundingMode.HALF_UP));
            out.put("totalIndexMb", totalIndex.setScale(2, RoundingMode.HALF_UP));
            out.put("totalFreeMb", totalFree.setScale(2, RoundingMode.HALF_UP));
            out.put("totalAllocatedMb", totalData.add(totalIndex).setScale(2, RoundingMode.HALF_UP));
            out.put("ordersEngine", ordersEngine);
            out.put("ordersRowFormat", ordersRowFormat);
            out.put("ordersDataMb", ordersData.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersIndexMb", ordersIndex.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersFreeMb", ordersFree.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersTotalMb", ordersData.add(ordersIndex).setScale(2, RoundingMode.HALF_UP));
            out.put("innodbFilePerTable", innodbFilePerTable);
            out.put("recommendedMinVolumeGb", 2);
            out.put("tables", tables);
        } catch (Exception ex) {
            out.put("available", false);
        }
        return out;
    }

    private static BigDecimal toDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return BigDecimal.ZERO;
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
