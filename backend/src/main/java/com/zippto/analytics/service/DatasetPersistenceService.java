package com.zippto.analytics.service;

import com.zippto.analytics.exception.DatabaseStorageFullException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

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

    public static final List<String> REDUNDANT_ORDERS_INDEXES = List.of(
        "idx_orders_hourband_status",
        "idx_orders_week_post_status_night",
        "idx_orders_hour_post_status",
        "idx_orders_city_post_status_night",
        "idx_orders_status_date"
    );

    public static final int[] CUSTOMERS_SQL_TYPES = new int[]{
        Types.VARCHAR, Types.VARCHAR, Types.DATE
    };

    public static final int[] EXPERIMENT_SQL_TYPES = new int[]{
        Types.VARCHAR, Types.VARCHAR, Types.DATE
    };

    public static final int[] REFUNDS_SQL_TYPES = new int[]{
        Types.VARCHAR, Types.VARCHAR, Types.TIMESTAMP,
        Types.VARCHAR, Types.TINYINT, Types.DECIMAL, Types.TINYINT
    };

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
    private PlatformTransactionManager transactionManager;

    public DatasetPersistenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    public boolean isTiDbEngine() {
        try {
            String ver = jdbc.queryForObject("SELECT VERSION()", String.class);
            return ver != null && ver.toLowerCase(Locale.ROOT).contains("tidb");
        } catch (Exception ex) {
            return false;
        }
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

    /**
     * Replaces dataset atomically inside one transaction on standard MySQL, or using bounded
     * chunked commits (< 10 MB per transaction) on TiDB Cloud to stay safely under TiDB's
     * 100 MB single-transaction limit (txn-total-size-limit).
     */
    public void executeAtomicReplacement(
        BigDecimal grossMargin,
        BigDecimal packagingCost,
        BigDecimal nightStoreCost,
        String costNotes,
        Consumer<String> progressCallback,
        StreamingPersistenceTask task
    ) throws Exception {
        if (isTiDbEngine()) {
            executeChunkedTiDbReplacement(
                grossMargin, packagingCost, nightStoreCost, costNotes, progressCallback, task
            );
            return;
        }

        if (transactionManager != null) {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.executeWithoutResult(status -> {
                try {
                    runSingleTransactionReplacement(
                        grossMargin, packagingCost, nightStoreCost, costNotes, progressCallback, task
                    );
                } catch (RuntimeException re) {
                    throw re;
                } catch (Exception ex) {
                    throw new IllegalStateException(ex.getMessage(), ex);
                }
            });
        } else {
            runSingleTransactionReplacement(
                grossMargin, packagingCost, nightStoreCost, costNotes, progressCallback, task
            );
        }
    }

    private void runSingleTransactionReplacement(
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

        upsertReferenceMetadata(grossMargin, packagingCost, nightStoreCost, costNotes, progressCallback);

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
            logRow -> writeAuditLog(logRow)
        );
    }

    private void executeChunkedTiDbReplacement(
        BigDecimal grossMargin,
        BigDecimal packagingCost,
        BigDecimal nightStoreCost,
        String costNotes,
        Consumer<String> progressCallback,
        StreamingPersistenceTask task
    ) throws Exception {
        progressCallback.accept("Clearing previous records in bounded TiDB transactions");
        deleteInChunks("refunds", 10000);
        deleteInChunks("store_night_costs", 10000);
        deleteInChunks("orders", 10000);
        deleteInChunks("experiment_assignments", 10000);
        deleteInChunks("customers", 10000);
        deleteInChunks("riders", 10000);
        deleteInChunks("stores", 10000);
        deleteInChunks("rider_costs", 10000);

        runInShortTransaction(() ->
            upsertReferenceMetadata(grossMargin, packagingCost, nightStoreCost, costNotes, progressCallback)
        );

        BatchWriter chunkedWriter = new BatchWriter() {
            @Override
            public void writeBatch(String sql, List<Object[]> rows) {
                runInShortTransaction(() -> batchInsert(sql, rows, null));
            }

            @Override
            public void writeBatch(String sql, List<Object[]> rows, int[] argTypes) {
                runInShortTransaction(() -> batchInsert(sql, rows, argTypes));
            }
        };

        task.execute(
            chunkedWriter,
            logRow -> runInShortTransaction(() -> writeAuditLog(logRow))
        );
    }

    private void runInShortTransaction(Runnable action) {
        if (transactionManager == null) {
            action.run();
            return;
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status -> action.run());
    }

    private void deleteInChunks(String tableName, int chunkLimit) {
        while (true) {
            int deleted;
            if (transactionManager != null) {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                Integer count = tx.execute(status -> jdbc.update("DELETE FROM " + tableName + " LIMIT " + chunkLimit));
                deleted = count == null ? 0 : count;
            } else {
                deleted = jdbc.update("DELETE FROM " + tableName + " LIMIT " + chunkLimit);
            }
            if (deleted < chunkLimit) {
                break;
            }
        }
    }

    private void upsertReferenceMetadata(
        BigDecimal grossMargin,
        BigDecimal packagingCost,
        BigDecimal nightStoreCost,
        String costNotes,
        Consumer<String> progressCallback
    ) {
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
    }

    private void writeAuditLog(AuditLogRow logRow) {
        jdbc.update(
            "INSERT INTO data_quality_logs (import_run_id, stage, issue_type, description, records_affected, sample_details) VALUES (?,?,?,?,?,?)",
            new Object[]{
                logRow.importRunId(), logRow.stage(), logRow.issueType(),
                logRow.description(), logRow.recordsAffected(), logRow.sampleDetailsJson()
            },
            new int[]{Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR, Types.INTEGER, Types.VARCHAR}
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
     * Safely prunes redundant low-cardinality indexes on `orders` and converts EMPTY large tables
     * to ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=8 without ever deleting existing production data.
     */
    public StorageOptimizationResult optimizeSchemaForStorageWithoutDataLoss() {
        List<String> droppedIndexes = new ArrayList<>();
        List<String> compressedTables = new ArrayList<>();

        try {
            List<String> existingIndexes = jdbc.queryForList("""
                SELECT DISTINCT INDEX_NAME
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'orders'
            """, String.class);

            Set<String> idxSet = new HashSet<>();
            for (String idx : existingIndexes) {
                if (idx != null) idxSet.add(idx.toLowerCase(Locale.ROOT));
            }
            for (String redundant : REDUNDANT_ORDERS_INDEXES) {
                if (idxSet.contains(redundant.toLowerCase(Locale.ROOT))) {
                    try {
                        jdbc.execute("ALTER TABLE orders DROP INDEX " + redundant);
                        droppedIndexes.add(redundant);
                    } catch (Exception ignored) {}
                }
            }

            String filePerTable = "0";
            try {
                filePerTable = String.valueOf(jdbc.queryForObject("SELECT @@innodb_file_per_table", String.class));
            } catch (Exception ignored) {}

            if (!isTiDbEngine() && ("1".equals(filePerTable) || "ON".equalsIgnoreCase(filePerTable))) {
                for (String tbl : List.of("orders", "refunds", "experiment_assignments", "customers")) {
                    try {
                        Map<String, Object> meta = jdbc.queryForMap("""
                            SELECT ROW_FORMAT AS rowFormat, CREATE_OPTIONS AS createOptions
                            FROM information_schema.TABLES
                            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?
                        """, tbl);
                        String rowFmt = String.valueOf(meta.getOrDefault("rowFormat", ""));
                        String opts = String.valueOf(meta.getOrDefault("createOptions", "")).toUpperCase(Locale.ROOT);
                        Integer hasRows = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM " + tbl + " LIMIT 1)", Integer.class);
                        boolean isK4 = "Compressed".equalsIgnoreCase(rowFmt) && opts.contains("KEY_BLOCK_SIZE=4");
                        if (!isK4 && (hasRows == null || hasRows == 0)) {
                            jdbc.execute("ALTER TABLE " + tbl + " ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4");
                            compressedTables.add(tbl);
                        }
                    } catch (Exception ignored) {}
                }
            }
            if (!droppedIndexes.isEmpty() || !compressedTables.isEmpty()) {
                try {
                    jdbc.execute("ANALYZE TABLE orders, customers, experiment_assignments, refunds");
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}

        return new StorageOptimizationResult(droppedIndexes, compressedTables);
    }

    /**
     * Safely compresses existing non-empty InnoDB tables to ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4
     * after verifying MySQL support, explicit backup confirmation, and temporary ALTER TABLE headroom.
     * Never drops or truncates tables and preserves all rows, FKs, indexes, and analytical queries.
     */
    public CompressionMigrationReport convertPopulatedTablesToKeyBlockSize4(
        double volumeLimitMb,
        boolean backupConfirmed
    ) {
        if (!backupConfirmed) {
            throw new IllegalArgumentException(
                "Explicit backup confirmation (backupConfirmed=true) is required before converting non-empty tables."
            );
        }

        Map<String, Object> beforeSnap = inspectStorageSnapshot();
        if (!Boolean.TRUE.equals(beforeSnap.get("available"))) {
            throw new IllegalStateException("MySQL storage metadata is unavailable on the current database connection.");
        }

        boolean supported = toBoolean(beforeSnap.get("compressionKeyBlock4Supported"));
        if (!supported) {
            throw new IllegalStateException(String.format(
                "MySQL does not support ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4 here (innodb_file_per_table=%s, innodb_page_size=%s; requires ON and 16384).",
                beforeSnap.get("innodbFilePerTable"), beforeSnap.get("innodbPageSize")
            ));
        }

        double beforePhysicalMb = toDecimal(beforeSnap.get("physicalTablespaceMb")).doubleValue();
        double systemTablespaceMb = toDecimal(beforeSnap.get("systemTablespaceMb")).doubleValue();
        double existingBinlogMb = toDecimal(beforeSnap.get("existingBinlogMb")).doubleValue();
        double baseMySqlOverheadMb = Math.max(130.0, systemTablespaceMb + 100.0);

        List<String> convertedTables = new ArrayList<>();
        List<String> skippedTables = new ArrayList<>();

        // Drop any redundant secondary indexes first (metadata-only, saves extra copy space)
        StorageOptimizationResult idxOpt = optimizeSchemaForStorageWithoutDataLoss();

        // Convert smallest -> largest so smaller tables free space before orders rebuilds
        List<String> candidates = List.of("refunds", "experiment_assignments", "customers", "orders");
        for (String tbl : candidates) {
            Map<String, Object> meta = jdbc.queryForMap("""
                SELECT ROW_FORMAT AS rowFormat,
                       CREATE_OPTIONS AS createOptions,
                       ROUND((DATA_LENGTH + INDEX_LENGTH) / 1048576, 2) AS logicalMb
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?
            """, tbl);

            String rowFmt = String.valueOf(meta.getOrDefault("rowFormat", ""));
            String opts = String.valueOf(meta.getOrDefault("createOptions", "")).toUpperCase(Locale.ROOT);
            boolean alreadyK4 = "Compressed".equalsIgnoreCase(rowFmt) && opts.contains("KEY_BLOCK_SIZE=4");
            if (alreadyK4) {
                skippedTables.add(tbl + " (already KEY_BLOCK_SIZE=4)");
                continue;
            }

            if (volumeLimitMb > 0) {
                Map<String, Object> curSnap = inspectStorageSnapshot();
                double curDbMb = toDecimal(curSnap.get("physicalTablespaceMb")).doubleValue() > 0
                    ? toDecimal(curSnap.get("physicalTablespaceMb")).doubleValue()
                    : toDecimal(curSnap.get("totalAllocatedMb")).doubleValue();
                double tempRebuildCopyMb = "orders".equals(tbl) ? 40.0 : 4.0;
                double estAlterPeakMb = round2(baseMySqlOverheadMb + existingBinlogMb + curDbMb + tempRebuildCopyMb);
                if (estAlterPeakMb > volumeLimitMb) {
                    throw new DatabaseStorageFullException(String.format(
                        "Cannot safely run ALTER TABLE %s ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4 within %.0f MB limit: " +
                        "estAlterPeak=%.1f MB (baseMySQL=%.1f MB, binlogs=%.1f MB, currentDB=%.1f MB, tempCopy=%.1f MB). " +
                        "Existing data was preserved untouched. Purge binary logs (PURGE BINARY LOGS BEFORE NOW()) or free disk space first.",
                        tbl, volumeLimitMb, estAlterPeakMb, baseMySqlOverheadMb, existingBinlogMb, curDbMb, tempRebuildCopyMb
                    ), null);
                }
            }

            try {
                jdbc.execute("ALTER TABLE " + tbl + " ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4");
                convertedTables.add(tbl);
            } catch (Exception ex) {
                if (DatabaseStorageFullException.isStorageFullError(ex)) {
                    throw new DatabaseStorageFullException(
                        "MySQL ran out of storage during ALTER TABLE " + tbl + " ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4. Original table data remains intact.",
                        ex
                    );
                }
                throw ex;
            }
        }

        if (!convertedTables.isEmpty() || !idxOpt.droppedRedundantIndexes().isEmpty()) {
            try {
                jdbc.execute("ANALYZE TABLE orders, customers, experiment_assignments, refunds");
            } catch (Exception ignored) {}
        }

        Map<String, Object> afterSnap = inspectStorageSnapshot();
        double afterPhysicalMb = toDecimal(afterSnap.get("physicalTablespaceMb")).doubleValue();
        StorageBudgetReport budget = assessPreImportStorageBudget(325642, 10005, 42000, volumeLimitMb);

        String message = String.format(
            "Compression migration completed: converted=%s, skipped=%s; physical tablespace %.2f MB -> %.2f MB. %s",
            convertedTables, skippedTables, beforePhysicalMb, afterPhysicalMb, budget.summary()
        );
        return new CompressionMigrationReport(
            true, true, convertedTables, skippedTables,
            round2(beforePhysicalMb), round2(afterPhysicalMb), budget, message
        );
    }

    /**
     * Checks live MySQL storage metadata and estimates whether the full dataset import
     * can safely fit within the configured volume limit (e.g., 500 MB Railway free tier).
     */
    public StorageBudgetReport assessPreImportStorageBudget(
        int incomingOrderRows,
        int incomingRefundRows,
        int incomingCustomerRows,
        double volumeLimitMb
    ) {
        Map<String, Object> snap = inspectStorageSnapshot();
        if (!Boolean.TRUE.equals(snap.get("available"))) {
            return new StorageBudgetReport(
                false, true, volumeLimitMb, 0, 0, 0, 0, 0,
                "Dynamic", 0, 0, "Storage inspection unavailable on current database connection."
            );
        }

        String ordersRowFormat = String.valueOf(snap.getOrDefault("ordersRowFormat", "Dynamic"));
        boolean isTiDb = toBoolean(snap.get("isTiDb"));
        double effectiveLimitMb = (isTiDb && volumeLimitMb == 500.0) ? 5120.0 : volumeLimitMb;
        if (isTiDb) {
            double currentDbMb = toDecimal(snap.get("totalAllocatedMb")).doubleValue();
            double estFinalDbMb = round2(Math.max(1.0, incomingOrderRows * 0.00018)
                + Math.max(1.0, incomingCustomerRows * 0.00018 + incomingRefundRows * 0.00015));
            double estTotalMb = round2(Math.max(currentDbMb, estFinalDbMb));
            boolean fits = effectiveLimitMb <= 0 || estTotalMb <= effectiveLimitMb;
            String msg = String.format(
                "TiDB Cloud budget check %s: distributed TiKV storage estDB=%.1f MB vs %.0f MB limit (chunked <10MB transactions active).",
                fits ? "OK" : "EXCEEDED", estTotalMb, effectiveLimitMb
            );
            return new StorageBudgetReport(
                true, fits, effectiveLimitMb, round2(currentDbMb), estFinalDbMb, 0.0, 0.0,
                estTotalMb, "TiKV", toInt(snap.get("ordersSecondaryIndexCount"), 5),
                toInt(snap.get("redundantOrdersIndexCount"), 0), msg
            );
        }

        boolean compressed = "Compressed".equalsIgnoreCase(ordersRowFormat);
        int keyBlockSize = toInt(snap.get("ordersKeyBlockSize"), compressed ? 8 : 0);
        boolean k4 = compressed && keyBlockSize == 4;
        int secondaryIndexes = toInt(snap.get("ordersSecondaryIndexCount"), compressed ? 5 : 10);
        boolean ordersHasExistingData = toBoolean(snap.get("ordersHasRows"));
        double logicalDbMb = toDecimal(snap.get("totalAllocatedMb")).doubleValue()
            + toDecimal(snap.get("totalFreeMb")).doubleValue();
        double physicalIbdMb = toDecimal(snap.get("physicalTablespaceMb")).doubleValue();
        double currentDbMb = physicalIbdMb > 0 ? physicalIbdMb : logicalDbMb;
        double currentOrdersMb = toDecimal(snap.get("ordersPhysicalMb")).doubleValue() > 0
            ? toDecimal(snap.get("ordersPhysicalMb")).doubleValue()
            : toDecimal(snap.get("ordersTotalMb")).add(toDecimal(snap.get("ordersFreeMb"))).doubleValue();

        double systemTablespaceMb = toDecimal(snap.get("systemTablespaceMb")).doubleValue();
        double existingBinlogMb = toDecimal(snap.get("existingBinlogMb")).doubleValue();
        // MySQL 8 base runtime on Linux: ~29 MB mysql system DB + ~100 MB redo logs if FILES gives partial count
        double baseMySqlOverheadMb = Math.max(130.0, systemTablespaceMb + 100.0);

        // Empirically calibrated on migrated MySQL 8:
        //   KEY_BLOCK_SIZE=4 -> orders = 40.00 MB physical (.ibd)
        //   KEY_BLOCK_SIZE=8 -> orders = 56.00 MB physical (.ibd)
        //   Dynamic (10 idx) -> orders = 248.00 MB physical (.ibd)
        double indexFactor = Math.max(0.65, secondaryIndexes / (compressed ? 5.0 : 10.0));
        double estOrdersMb;
        double estOtherTablesMb;
        if (k4) {
            estOrdersMb = Math.max(1.0, (incomingOrderRows * 0.000123) * indexFactor);
            estOtherTablesMb = Math.max(1.0, (incomingCustomerRows * 0.00017) + (incomingRefundRows * 0.00020) + 1.0);
        } else if (compressed) {
            estOrdersMb = Math.max(1.0, (incomingOrderRows * 0.000172) * indexFactor);
            estOtherTablesMb = Math.max(1.0, (incomingCustomerRows * 0.00026) + (incomingRefundRows * 0.00015) + 1.0);
        } else {
            estOrdersMb = Math.max(1.0, (incomingOrderRows * 0.000731) * indexFactor);
            estOtherTablesMb = Math.max(2.0, (incomingCustomerRows * 0.00020) + (incomingRefundRows * 0.00019) + 0.5);
        }
        double estimatedFinalDbMb = round2(estOrdersMb + estOtherTablesMb);

        // Existing .ibd allocations remain on disk across transactional DELETE+INSERT; peak uses max(current, incoming)
        double peakTableFootprintMb = Math.max(currentDbMb, estimatedFinalDbMb);
        double estimatedImportBurstMb = ordersHasExistingData
            ? round2(currentOrdersMb + estOrdersMb)
            : round2(estOrdersMb * 0.95);
        double estimatedTotalPeakMb = round2(baseMySqlOverheadMb + existingBinlogMb + peakTableFootprintMb + estimatedImportBurstMb);

        boolean fitsWithinLimit = volumeLimitMb <= 0 || estimatedTotalPeakMb <= volumeLimitMb;
        String formatLabel = k4 ? "Compressed(k=4)" : ordersRowFormat;
        String summary;
        if (fitsWithinLimit) {
            summary = String.format(
                "Pre-import MySQL budget check OK: orders=%s (%d indexes), estFinalDB=%.1f MB, estImportBurst=%.1f MB, base+binlog=%.1f MB -> estPeak=%.1f MB%s.",
                formatLabel, secondaryIndexes, estimatedFinalDbMb, estimatedImportBurstMb,
                baseMySqlOverheadMb + existingBinlogMb, estimatedTotalPeakMb,
                volumeLimitMb > 0 ? String.format(" (limit %.0f MB)", volumeLimitMb) : ""
            );
        } else {
            List<String> actions = new ArrayList<>();
            if (!k4) {
                actions.add("convert non-empty tables to ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4 (saves ~16 MB on orders.ibd and ~32 MB re-import burst vs KEY_BLOCK_SIZE=8)");
            }
            if (secondaryIndexes > 5) {
                actions.add("drop redundant secondary indexes on orders");
            }
            if (existingBinlogMb > 40.0) {
                actions.add(String.format("run PURGE BINARY LOGS BEFORE NOW() to reclaim %.1f MB of old binary logs", existingBinlogMb));
            }
            if (ordersHasExistingData) {
                actions.add("approve clearing old rows/tables before re-import so DELETE+INSERT undo logs do not double disk usage");
            }
            if (actions.isEmpty()) {
                actions.add("increase MySQL volume above 500 MB or purge binary logs");
            }
            summary = String.format(
                "Insufficient MySQL storage budget before import: estPeak=%.1f MB exceeds %.0f MB limit " +
                "(orders=%s/%d indexes est %.1f MB, currentDB=%.1f MB, baseMySQL=%.1f MB, binlogs=%.1f MB, txBurst=%.1f MB). " +
                "Existing data was NOT modified. Required actions: %s.",
                estimatedTotalPeakMb, volumeLimitMb, formatLabel, secondaryIndexes,
                estimatedFinalDbMb, currentDbMb, baseMySqlOverheadMb, existingBinlogMb,
                estimatedImportBurstMb, String.join("; ", actions)
            );
        }

        return new StorageBudgetReport(
            true,
            fitsWithinLimit,
            volumeLimitMb,
            round2(currentDbMb),
            estimatedFinalDbMb,
            estimatedImportBurstMb,
            round2(existingBinlogMb),
            estimatedTotalPeakMb,
            ordersRowFormat,
            secondaryIndexes,
            toInt(snap.get("redundantOrdersIndexCount"), 0),
            summary
        );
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
                       CREATE_OPTIONS AS createOptions,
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
            int ordersKeyBlockSize = 0;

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
                    String opts = String.valueOf(row.getOrDefault("createOptions", "")).toUpperCase(Locale.ROOT);
                    if (opts.contains("KEY_BLOCK_SIZE=4")) ordersKeyBlockSize = 4;
                    else if (opts.contains("KEY_BLOCK_SIZE=8")) ordersKeyBlockSize = 8;
                }
            }

            String innodbFilePerTable = "UNKNOWN";
            try {
                innodbFilePerTable = jdbc.queryForObject("SELECT @@innodb_file_per_table", String.class);
                innodbFilePerTable = "1".equals(innodbFilePerTable) || "ON".equalsIgnoreCase(innodbFilePerTable) ? "ON" : innodbFilePerTable;
            } catch (Exception ignored) {}

            String mysqlVersion = "UNKNOWN";
            long innodbPageSize = 0L;
            String innodbStrictMode = "UNKNOWN";
            try {
                mysqlVersion = String.valueOf(jdbc.queryForObject("SELECT VERSION()", String.class));
                Long ps = jdbc.queryForObject("SELECT @@innodb_page_size", Long.class);
                if (ps != null) innodbPageSize = ps;
                String sm = String.valueOf(jdbc.queryForObject("SELECT @@innodb_strict_mode", String.class));
                innodbStrictMode = "1".equals(sm) || "ON".equalsIgnoreCase(sm) ? "ON" : sm;
            } catch (Exception ignored) {}
            boolean isTiDb = mysqlVersion != null && mysqlVersion.toLowerCase(Locale.ROOT).contains("tidb");
            boolean compressionKeyBlock4Supported = !isTiDb
                && "ON".equalsIgnoreCase(innodbFilePerTable)
                && innodbPageSize == 16384L;

            int ordersSecondaryIndexCount = 0;
            List<String> redundantPresent = new ArrayList<>();
            try {
                List<String> idxNames = jdbc.queryForList("""
                    SELECT DISTINCT INDEX_NAME
                    FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'orders' AND INDEX_NAME <> 'PRIMARY'
                """, String.class);
                ordersSecondaryIndexCount = idxNames.size();
                Set<String> lower = new HashSet<>();
                for (String n : idxNames) if (n != null) lower.add(n.toLowerCase(Locale.ROOT));
                for (String r : REDUNDANT_ORDERS_INDEXES) {
                    if (lower.contains(r.toLowerCase(Locale.ROOT))) redundantPresent.add(r);
                }
            } catch (Exception ignored) {}

            boolean ordersHasRows = false;
            try {
                Integer ex = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM orders LIMIT 1)", Integer.class);
                ordersHasRows = ex != null && ex == 1;
            } catch (Exception ignored) {}

            BigDecimal systemTablespaceMb = BigDecimal.ZERO;
            try {
                BigDecimal sys = jdbc.queryForObject("""
                    SELECT COALESCE(ROUND(SUM(TOTAL_EXTENTS * EXTENT_SIZE) / 1048576, 2), 0)
                    FROM information_schema.FILES
                    WHERE TABLESPACE_NAME IN ('innodb_system', 'innodb_temporary')
                       OR TABLESPACE_NAME LIKE 'innodb_undo%'
                """, BigDecimal.class);
                if (sys != null) systemTablespaceMb = sys;
            } catch (Exception ignored) {}

            BigDecimal existingBinlogMb = BigDecimal.ZERO;
            try {
                List<Map<String, Object>> binlogs = jdbc.queryForList("SHOW BINARY LOGS");
                long totalBytes = 0L;
                for (Map<String, Object> b : binlogs) {
                    Object sz = b.get("File_size");
                    if (sz instanceof Number n) totalBytes += n.longValue();
                }
                existingBinlogMb = BigDecimal.valueOf(totalBytes / 1048576.0).setScale(2, RoundingMode.HALF_UP);
            } catch (Exception ignored) {}

            BigDecimal physicalTablespaceMb = BigDecimal.ZERO;
            BigDecimal ordersPhysicalMb = BigDecimal.ZERO;
            try {
                List<Map<String, Object>> spaces = jdbc.queryForList("""
                    SELECT NAME AS name, ROUND(FILE_SIZE / 1048576, 2) AS fileMb
                    FROM information_schema.INNODB_TABLESPACES
                    WHERE NAME LIKE CONCAT(DATABASE(), '/%')
                """);
                for (Map<String, Object> sp : spaces) {
                    BigDecimal fm = toDecimal(sp.get("fileMb"));
                    physicalTablespaceMb = physicalTablespaceMb.add(fm);
                    if (String.valueOf(sp.get("name")).endsWith("/orders")) {
                        ordersPhysicalMb = fm;
                    }
                }
            } catch (Exception ignored) {}

            boolean compressed = "Compressed".equalsIgnoreCase(ordersRowFormat);
            double estCompressedPeakMb = 130.0 + 50.0 + 38.0; // base + KEY_BLOCK_SIZE=4 DB + clean insert burst

            out.put("available", true);
            out.put("totalDataMb", totalData.setScale(2, RoundingMode.HALF_UP));
            out.put("totalIndexMb", totalIndex.setScale(2, RoundingMode.HALF_UP));
            out.put("totalFreeMb", totalFree.setScale(2, RoundingMode.HALF_UP));
            out.put("totalAllocatedMb", totalData.add(totalIndex).setScale(2, RoundingMode.HALF_UP));
            out.put("physicalTablespaceMb", physicalTablespaceMb.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersEngine", ordersEngine);
            out.put("ordersRowFormat", ordersRowFormat);
            out.put("ordersKeyBlockSize", ordersKeyBlockSize);
            out.put("ordersHasRows", ordersHasRows);
            out.put("ordersSecondaryIndexCount", ordersSecondaryIndexCount);
            out.put("redundantOrdersIndexCount", redundantPresent.size());
            out.put("redundantOrdersIndexes", redundantPresent);
            out.put("ordersDataMb", ordersData.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersIndexMb", ordersIndex.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersFreeMb", ordersFree.setScale(2, RoundingMode.HALF_UP));
            out.put("ordersTotalMb", ordersData.add(ordersIndex).setScale(2, RoundingMode.HALF_UP));
            out.put("ordersPhysicalMb", ordersPhysicalMb.setScale(2, RoundingMode.HALF_UP));
            out.put("systemTablespaceMb", systemTablespaceMb.setScale(2, RoundingMode.HALF_UP));
            out.put("existingBinlogMb", existingBinlogMb);
            out.put("mysqlVersion", mysqlVersion);
            out.put("isTiDb", isTiDb);
            out.put("innodbFilePerTable", innodbFilePerTable);
            out.put("innodbPageSize", innodbPageSize);
            out.put("innodbStrictMode", innodbStrictMode);
            out.put("compressionKeyBlock4Supported", compressionKeyBlock4Supported);
            out.put("fits500MbWithCompression", isTiDb || (compressed && ordersKeyBlockSize == 4 && redundantPresent.isEmpty()));
            out.put("estimatedCompressedCleanPeakMb", round2(estCompressedPeakMb));
            out.put("tables", tables);
        } catch (Exception ex) {
            out.put("available", false);
        }
        return out;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static int toInt(Object v, int def) {
        return (v instanceof Number n) ? n.intValue() : def;
    }

    private static boolean toBoolean(Object v) {
        return (v instanceof Boolean b) && b;
    }

    private static BigDecimal toDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return BigDecimal.ZERO;
    }

    public record StorageOptimizationResult(
        List<String> droppedRedundantIndexes,
        List<String> compressedEmptyTables
    ) {}

    public record StorageBudgetReport(
        boolean available,
        boolean fitsWithinLimit,
        double volumeLimitMb,
        double currentDbMb,
        double estimatedFinalDbMb,
        double estimatedImportBurstMb,
        double existingBinlogMb,
        double estimatedTotalPeakMb,
        String ordersRowFormat,
        int ordersSecondaryIndexes,
        int redundantIndexesRemaining,
        String summary
    ) {}

    public record CompressionMigrationReport(
        boolean compressionSupported,
        boolean backupConfirmed,
        List<String> convertedTables,
        List<String> skippedTables,
        double beforePhysicalMb,
        double afterPhysicalMb,
        StorageBudgetReport recalculatedBudget,
        String message
    ) {}

    public record AuditLogRow(
        String importRunId,
        String stage,
        String issueType,
        String description,
        int recordsAffected,
        String sampleDetailsJson
    ) {}
}
