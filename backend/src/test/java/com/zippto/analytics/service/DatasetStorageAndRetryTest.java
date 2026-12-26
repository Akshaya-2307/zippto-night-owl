package com.zippto.analytics.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zippto.analytics.controller.DataIngestionController;
import com.zippto.analytics.entity.ImportRunEntity;
import com.zippto.analytics.exception.DatabaseStorageFullException;
import com.zippto.analytics.repository.ImportRunRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class DatasetStorageAndRetryTest {

    @Test
    void detectsMySqlError1114InCauseChain() {
        SQLException mysql1114 = new SQLException("The table 'orders' is full", "HY000", 1114);
        UncategorizedSQLException springWrap = new UncategorizedSQLException(
            "PreparedStatementCallback", "INSERT INTO orders ...", mysql1114
        );
        assertTrue(DatabaseStorageFullException.isStorageFullError(springWrap));

        SQLException duplicateKey = new SQLException("Duplicate entry", "23000", 1062);
        assertFalse(DatabaseStorageFullException.isStorageFullError(duplicateKey));
    }

    @Test
    void persistenceSkipsDeleteOnEmptyTablesAndChunksAtBatchSize500() throws Exception {
        List<String> deleteCalls = new ArrayList<>();
        List<Integer> batchChunkSizes = new ArrayList<>();
        List<int[]> batchArgTypes = new ArrayList<>();

        JdbcTemplate stubJdbc = new JdbcTemplate() {
            @Override
            public <T> T queryForObject(String sql, Class<T> requiredType) throws DataAccessException {
                if (sql != null && sql.startsWith("SELECT EXISTS")) {
                    return requiredType.cast(0);
                }
                return null;
            }

            @Override
            public int update(String sql) throws DataAccessException {
                if (sql != null && sql.startsWith("DELETE FROM ")) {
                    deleteCalls.add(sql);
                }
                return 0;
            }

            @Override
            public int update(String sql, Object... args) throws DataAccessException {
                return 1;
            }

            @Override
            public int[] batchUpdate(String sql, List<Object[]> batchArgs, int[] argTypes) throws DataAccessException {
                batchChunkSizes.add(batchArgs.size());
                batchArgTypes.add(argTypes);
                return new int[batchArgs.size()];
            }
        };

        DatasetPersistenceService svc = new DatasetPersistenceService(stubJdbc);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 1200; i++) {
            rows.add(new Object[24]);
        }

        svc.executeAtomicReplacement(
            new BigDecimal("0.2200"),
            new BigDecimal("18.00"),
            new BigDecimal("4500.00"),
            "notes",
            msg -> {},
            (writer, audit) -> writer.writeBatch(
                "INSERT INTO orders VALUES (?)", rows, DatasetPersistenceService.ORDERS_SQL_TYPES
            )
        );

        assertTrue(deleteCalls.isEmpty(), "Empty tables must not execute unnecessary DELETE statements");
        assertEquals(List.of(500, 500, 200), batchChunkSizes);
        assertEquals(3, batchArgTypes.size());
        for (int[] types : batchArgTypes) {
            assertSame(DatasetPersistenceService.ORDERS_SQL_TYPES, types);
        }
    }

    @Test
    void storageFullDuringImportResetsLockEvenIfStatusSaveFails(@TempDir Path dir) throws Exception {
        writeMinimalDataset(dir);

        DatasetPersistenceService failingPersistence = new DatasetPersistenceService(new JdbcTemplate()) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.of("available", false);
            }

            @Override
            public void executeAtomicReplacement(
                BigDecimal grossMargin,
                BigDecimal packagingCost,
                BigDecimal nightStoreCost,
                String costNotes,
                Consumer<String> progressCallback,
                StreamingPersistenceTask task
            ) {
                throw new UncategorizedSQLException(
                    "PreparedStatementCallback",
                    "INSERT INTO orders",
                    new SQLException("The table 'orders' is full", "HY000", 1114)
                );
            }
        };

        AtomicInteger saveCalls = new AtomicInteger();
        ImportRunRepository stubRepo = (ImportRunRepository) Proxy.newProxyInstance(
            ImportRunRepository.class.getClassLoader(),
            new Class<?>[]{ImportRunRepository.class},
            (proxy, method, args) -> {
                if ("save".equals(method.getName())) {
                    if (saveCalls.incrementAndGet() == 1) {
                        return args[0];
                    }
                    throw new UncategorizedSQLException(
                        "save", "UPDATE import_runs", new SQLException("Disk full", "HY000", 1114)
                    );
                }
                if (method.getReturnType().equals(java.util.Optional.class)) {
                    return java.util.Optional.empty();
                }
                return null;
            }
        );

        DatasetImportService importService = new DatasetImportService(
            failingPersistence, stubRepo, new ObjectMapper()
        );

        DatabaseStorageFullException thrown = assertThrows(
            DatabaseStorageFullException.class,
            () -> importService.importFromDirectory(dir)
        );
        assertTrue(thrown.getMessage().contains("Error 1114"));
        assertFalse(importService.isRunning(), "Import lock must always reset so retry is never deadlocked");
        assertEquals(0, importService.getLatestStatus().get("progressPct"));
    }

    @Test
    void stagedImportCreatesMissingDirectoryAndFailsCleanlyWhenFilesAreAbsent(@TempDir Path tempRoot) {
        Path missingDir = tempRoot.resolve("missing/data/extracted");
        assertFalse(Files.exists(missingDir));

        AtomicReference<ImportRunEntity> latestSaved = new AtomicReference<>();
        ImportRunRepository repo = (ImportRunRepository) Proxy.newProxyInstance(
            ImportRunRepository.class.getClassLoader(),
            new Class<?>[]{ImportRunRepository.class},
            (proxy, method, args) -> {
                if ("save".equals(method.getName())) {
                    latestSaved.set((ImportRunEntity) args[0]);
                    return args[0];
                }
                if (method.getReturnType().equals(java.util.Optional.class)) {
                    return java.util.Optional.ofNullable(latestSaved.get());
                }
                return null;
            }
        );

        DatasetImportService importService = new DatasetImportService(
            new DatasetPersistenceService(new JdbcTemplate()), repo, new ObjectMapper()
        );
        ReflectionTestUtils.setField(importService, "datasetDir", missingDir.toString());

        IllegalArgumentException thrown = assertThrows(
            IllegalArgumentException.class,
            importService::importFromConfiguredDirectory
        );
        assertTrue(Files.isDirectory(missingDir), "Configured dataset directory should be created automatically");
        assertTrue(thrown.getMessage().contains("Missing required dataset files"));
        assertNotNull(latestSaved.get());
        assertEquals("FAILED", latestSaved.get().getStatus());
    }

    @Test
    void zipUploadAndStagedImportEndToEndWhenDirectoryIsInitiallyMissing(@TempDir Path tempRoot) throws Exception {
        Path sharedDir = tempRoot.resolve("volume/data/extracted");
        assertFalse(Files.exists(sharedDir));

        // Populate source files cleanly in a separate staging folder to build a valid ZIP
        Path zipSource = tempRoot.resolve("source");
        Files.createDirectories(zipSource);
        writeMinimalDataset(zipSource);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos);
             var files = Files.list(zipSource)) {
            for (Path f : files.toList()) {
                zos.putNextEntry(new ZipEntry("nested/" + f.getFileName().toString()));
                zos.write(Files.readAllBytes(f));
                zos.closeEntry();
            }
        }

        AtomicInteger persistedRuns = new AtomicInteger();
        DatasetPersistenceService trackingPersistence = new DatasetPersistenceService(new JdbcTemplate()) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.of("available", false);
            }

            @Override
            public void executeAtomicReplacement(
                BigDecimal grossMargin,
                BigDecimal packagingCost,
                BigDecimal nightStoreCost,
                String costNotes,
                Consumer<String> progressCallback,
                StreamingPersistenceTask task
            ) throws Exception {
                BatchWriter noOpWriter = (sql, rows) -> {};
                task.execute(noOpWriter, audit -> {});
                persistedRuns.incrementAndGet();
            }
        };

        AtomicReference<ImportRunEntity> latestSaved = new AtomicReference<>();
        ImportRunRepository repo = (ImportRunRepository) Proxy.newProxyInstance(
            ImportRunRepository.class.getClassLoader(),
            new Class<?>[]{ImportRunRepository.class},
            (proxy, method, args) -> {
                if ("save".equals(method.getName())) {
                    latestSaved.set((ImportRunEntity) args[0]);
                    return args[0];
                }
                if (method.getReturnType().equals(java.util.Optional.class)) {
                    return java.util.Optional.ofNullable(latestSaved.get());
                }
                return null;
            }
        );

        DatasetImportService importService = new DatasetImportService(trackingPersistence, repo, new ObjectMapper());
        ReflectionTestUtils.setField(importService, "datasetDir", sharedDir.toString());

        DataIngestionController controller = new DataIngestionController(importService);
        ReflectionTestUtils.setField(controller, "adminApiKey", "test-key");

        MockMultipartFile zipFile = new MockMultipartFile(
            "file", "zippto_night_owl.zip", "application/zip", baos.toByteArray()
        );

        var uploadResp = controller.uploadZip(zipFile, true, "true", "test-key");
        assertEquals(201, uploadResp.getStatusCode().value());
        assertTrue(Files.isDirectory(sharedDir));
        assertTrue(Files.isRegularFile(sharedDir.resolve("orders.csv")));
        assertEquals(1, persistedRuns.get());

        // Subsequent Run Staged Import reads from the same sharedDir without re-uploading
        var importResp = controller.triggerImport(true, "true", "test-key");
        assertEquals(200, importResp.getStatusCode().value());
        assertEquals("COMPLETED", importResp.getBody().get("status"));
        assertEquals(2, persistedRuns.get());
    }

    @Test
    void storageBudgetFitsWithin500MbWhenCompressedAndPruned() {
        DatasetPersistenceService svc = new DatasetPersistenceService(new JdbcTemplate()) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.of(
                    "available", true,
                    "ordersRowFormat", "Compressed",
                    "ordersSecondaryIndexCount", 5,
                    "ordersHasRows", false,
                    "totalAllocatedMb", new BigDecimal("0.00"),
                    "totalFreeMb", new BigDecimal("0.00"),
                    "systemTablespaceMb", new BigDecimal("30.00"),
                    "existingBinlogMb", new BigDecimal("5.00"),
                    "redundantOrdersIndexCount", 0
                );
            }
        };

        var report = svc.assessPreImportStorageBudget(325642, 10005, 42000, 500.0);
        assertTrue(report.available());
        assertTrue(report.fitsWithinLimit(), "Compressed 3-composite-index layout should fit within 500 MB");
        assertTrue(report.estimatedFinalDbMb() < 75.0);
        assertTrue(report.estimatedTotalPeakMb() < 350.0);
    }

    @Test
    void keyBlockSize4DropsPopulatedReimportPeakSafelyBelow500Mb() {
        // Simulates the 512.9 MB Railway scenario at KEY_BLOCK_SIZE=8 vs KEY_BLOCK_SIZE=4
        DatasetPersistenceService k8Svc = new DatasetPersistenceService(new JdbcTemplate()) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.ofEntries(
                    Map.entry("available", true),
                    Map.entry("ordersRowFormat", "Compressed"),
                    Map.entry("ordersKeyBlockSize", 8),
                    Map.entry("ordersSecondaryIndexCount", 5),
                    Map.entry("ordersHasRows", true),
                    Map.entry("physicalTablespaceMb", new BigDecimal("72.04")),
                    Map.entry("ordersPhysicalMb", new BigDecimal("56.00")),
                    Map.entry("systemTablespaceMb", new BigDecimal("190.00")),
                    Map.entry("existingBinlogMb", new BigDecimal("35.00")),
                    Map.entry("redundantOrdersIndexCount", 0)
                );
            }
        };
        var k8Report = k8Svc.assessPreImportStorageBudget(325642, 10005, 42000, 500.0);
        assertFalse(k8Report.fitsWithinLimit(), "KEY_BLOCK_SIZE=8 re-import with 35MB binlog & 190MB sys exceeds 500 MB");

        DatasetPersistenceService k4Svc = new DatasetPersistenceService(new JdbcTemplate()) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.ofEntries(
                    Map.entry("available", true),
                    Map.entry("ordersRowFormat", "Compressed"),
                    Map.entry("ordersKeyBlockSize", 4),
                    Map.entry("ordersSecondaryIndexCount", 5),
                    Map.entry("ordersHasRows", true),
                    Map.entry("physicalTablespaceMb", new BigDecimal("50.04")),
                    Map.entry("ordersPhysicalMb", new BigDecimal("40.00")),
                    Map.entry("systemTablespaceMb", new BigDecimal("190.00")),
                    Map.entry("existingBinlogMb", new BigDecimal("35.00")),
                    Map.entry("redundantOrdersIndexCount", 0)
                );
            }
        };
        var k4Report = k4Svc.assessPreImportStorageBudget(325642, 10005, 42000, 500.0);
        assertTrue(k4Report.fitsWithinLimit(), "KEY_BLOCK_SIZE=4 must bring the same re-import safely under 500 MB");
        assertTrue(k4Report.estimatedTotalPeakMb() < 470.0);
    }

    @Test
    void storageBudgetRejectsBeforeImportWhenUncompressedDynamicExceeds500Mb(@TempDir Path tempRoot) throws Exception {
        writeMinimalDataset(tempRoot);

        AtomicInteger replacementCalls = new AtomicInteger();
        DatasetPersistenceService overloadedPersistence = new DatasetPersistenceService(new JdbcTemplate()) {
            @Override
            public StorageOptimizationResult optimizeSchemaForStorageWithoutDataLoss() {
                return new StorageOptimizationResult(List.of(), List.of());
            }

            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.ofEntries(
                    Map.entry("available", true),
                    Map.entry("ordersRowFormat", "Dynamic"),
                    Map.entry("ordersSecondaryIndexCount", 10),
                    Map.entry("ordersHasRows", true),
                    Map.entry("totalAllocatedMb", new BigDecimal("248.47")),
                    Map.entry("totalFreeMb", new BigDecimal("16.00")),
                    Map.entry("ordersTotalMb", new BigDecimal("238.16")),
                    Map.entry("ordersFreeMb", new BigDecimal("4.00")),
                    Map.entry("systemTablespaceMb", new BigDecimal("150.00")),
                    Map.entry("existingBinlogMb", new BigDecimal("120.00")),
                    Map.entry("redundantOrdersIndexCount", 5)
                );
            }

            @Override
            public void executeAtomicReplacement(
                BigDecimal grossMargin, BigDecimal packagingCost, BigDecimal nightStoreCost,
                String costNotes, Consumer<String> progressCallback, StreamingPersistenceTask task
            ) {
                replacementCalls.incrementAndGet();
            }
        };

        AtomicReference<ImportRunEntity> latestSaved = new AtomicReference<>();
        ImportRunRepository repo = (ImportRunRepository) Proxy.newProxyInstance(
            ImportRunRepository.class.getClassLoader(),
            new Class<?>[]{ImportRunRepository.class},
            (proxy, method, args) -> {
                if ("save".equals(method.getName())) {
                    latestSaved.set((ImportRunEntity) args[0]);
                    return args[0];
                }
                if (method.getReturnType().equals(java.util.Optional.class)) {
                    return java.util.Optional.ofNullable(latestSaved.get());
                }
                return null;
            }
        );

        DatasetImportService svc = new DatasetImportService(overloadedPersistence, repo, new ObjectMapper());
        ReflectionTestUtils.setField(svc, "mysqlVolumeLimitMb", 500.0);

        DatabaseStorageFullException ex = assertThrows(
            DatabaseStorageFullException.class,
            () -> svc.importFromDirectory(tempRoot)
        );
        assertEquals(0, replacementCalls.get(), "Must abort before deleting or modifying existing DB rows");
        assertTrue(ex.getMessage().contains("500 MB"));
        assertNotNull(latestSaved.get());
        assertEquals("FAILED", latestSaved.get().getStatus());
    }

    @Test
    void optimizeSchemaDropsRedundantIndexesAndSkipsNonEmptyTables() {
        List<String> executedDdls = new ArrayList<>();
        JdbcTemplate stubJdbc = new JdbcTemplate() {
            @Override
            public <T> List<T> queryForList(String sql, Class<T> elementType) throws DataAccessException {
                return List.of(
                    elementType.cast("PRIMARY"),
                    elementType.cast("idx_orders_hourband_status"),
                    elementType.cast("idx_orders_post_status_night")
                );
            }

            @Override
            public <T> T queryForObject(String sql, Class<T> requiredType) throws DataAccessException {
                if (sql.contains("@@innodb_file_per_table")) {
                    return requiredType.cast("1");
                }
                if (sql.contains("FROM orders")) {
                    return requiredType.cast(1); // populated: must NOT alter/risk data
                }
                return requiredType.cast(0); // empty: safe to compress & reclaim pages
            }

            @Override
            public Map<String, Object> queryForMap(String sql, Object... args) throws DataAccessException {
                return Map.of("rowFormat", "Dynamic", "createOptions", "");
            }

            @Override
            public void execute(String sql) throws DataAccessException {
                executedDdls.add(sql);
            }
        };

        DatasetPersistenceService svc = new DatasetPersistenceService(stubJdbc);
        var result = svc.optimizeSchemaForStorageWithoutDataLoss();

        assertEquals(List.of("idx_orders_hourband_status"), result.droppedRedundantIndexes());
        assertFalse(result.compressedEmptyTables().contains("orders"), "Must never alter populated orders table automatically");
        assertTrue(result.compressedEmptyTables().containsAll(List.of("refunds", "experiment_assignments", "customers")));
        assertTrue(executedDdls.contains("ALTER TABLE orders DROP INDEX idx_orders_hourband_status"));
        assertFalse(executedDdls.stream().anyMatch(s -> s.startsWith("ALTER TABLE orders ROW_FORMAT")));
    }

    @Test
    void populatedCompressionRequiresBackupAndRespects500MbAlterBudget() {
        List<String> executedDdls = new ArrayList<>();
        JdbcTemplate stubJdbc = new JdbcTemplate() {
            @Override
            public <T> List<T> queryForList(String sql, Class<T> elementType) throws DataAccessException {
                return List.of(elementType.cast("PRIMARY"), elementType.cast("idx_orders_post_status_night"));
            }

            @Override
            public <T> T queryForObject(String sql, Class<T> requiredType) throws DataAccessException {
                if (sql.contains("@@innodb_file_per_table")) return requiredType.cast("1");
                if (sql.contains("VERSION()")) return requiredType.cast("8.0.23");
                if (sql.contains("@@innodb_page_size")) return requiredType.cast(16384L);
                if (sql.contains("@@innodb_strict_mode")) return requiredType.cast("1");
                if (sql.contains("FROM orders")) return requiredType.cast(1);
                return requiredType.cast(1);
            }

            @Override
            public Map<String, Object> queryForMap(String sql, Object... args) throws DataAccessException {
                return Map.of("rowFormat", "Compressed", "createOptions", "row_format=COMPRESSED KEY_BLOCK_SIZE=8");
            }

            @Override
            public void execute(String sql) throws DataAccessException {
                executedDdls.add(sql);
            }
        };

        DatasetPersistenceService svc = new DatasetPersistenceService(stubJdbc) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                boolean k4Done = executedDdls.contains("ALTER TABLE orders ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4");
                return Map.ofEntries(
                    Map.entry("available", true),
                    Map.entry("compressionKeyBlock4Supported", true),
                    Map.entry("innodbFilePerTable", "ON"),
                    Map.entry("innodbPageSize", 16384L),
                    Map.entry("ordersRowFormat", "Compressed"),
                    Map.entry("ordersKeyBlockSize", k4Done ? 4 : 8),
                    Map.entry("ordersSecondaryIndexCount", 5),
                    Map.entry("ordersHasRows", true),
                    Map.entry("physicalTablespaceMb", new BigDecimal(k4Done ? "50.04" : "72.04")),
                    Map.entry("ordersPhysicalMb", new BigDecimal(k4Done ? "40.00" : "56.00")),
                    Map.entry("systemTablespaceMb", new BigDecimal("190.00")),
                    Map.entry("existingBinlogMb", new BigDecimal("20.00")),
                    Map.entry("redundantOrdersIndexCount", 0)
                );
            }
        };

        assertThrows(IllegalArgumentException.class,
            () -> svc.convertPopulatedTablesToKeyBlockSize4(500.0, false));

        var report = svc.convertPopulatedTablesToKeyBlockSize4(500.0, true);
        assertTrue(report.compressionSupported());
        assertEquals(List.of("refunds", "experiment_assignments", "customers", "orders"), report.convertedTables());
        assertEquals(50.04, report.afterPhysicalMb());
        assertTrue(report.recalculatedBudget().fitsWithinLimit());
        assertTrue(report.recalculatedBudget().estimatedTotalPeakMb() < 460.0);
        assertFalse(executedDdls.stream().anyMatch(s -> s.toUpperCase().contains("DROP TABLE") || s.toUpperCase().contains("TRUNCATE")));
    }

    @Test
    void tidbEngineUses5GbBudgetAndChunkedDeleteAndBatchTransactions() throws Exception {
        List<String> executedSqls = new ArrayList<>();
        JdbcTemplate tidbStub = new JdbcTemplate() {
            @Override
            public <T> T queryForObject(String sql, Class<T> requiredType) throws DataAccessException {
                if ("SELECT VERSION()".equals(sql)) {
                    return requiredType.cast("8.0.11-TiDB-v7.5.2-serverless");
                }
                return null;
            }

            @Override
            public int update(String sql) throws DataAccessException {
                executedSqls.add(sql);
                return 0;
            }

            @Override
            public int update(String sql, Object... args) throws DataAccessException {
                return 1;
            }

            @Override
            public int[] batchUpdate(String sql, List<Object[]> batchArgs, int[] argTypes) throws DataAccessException {
                executedSqls.add("BATCH:" + batchArgs.size());
                return new int[batchArgs.size()];
            }
        };

        DatasetPersistenceService svc = new DatasetPersistenceService(tidbStub) {
            @Override
            public Map<String, Object> inspectStorageSnapshot() {
                return Map.ofEntries(
                    Map.entry("available", true),
                    Map.entry("isTiDb", true),
                    Map.entry("mysqlVersion", "8.0.11-TiDB-v7.5.2-serverless"),
                    Map.entry("totalAllocatedMb", new BigDecimal("80.00")),
                    Map.entry("ordersSecondaryIndexCount", 5),
                    Map.entry("redundantOrdersIndexCount", 0)
                );
            }
        };

        assertTrue(svc.isTiDbEngine());
        var budget = svc.assessPreImportStorageBudget(325642, 10005, 42000, 500.0);
        assertTrue(budget.fitsWithinLimit(), "TiDB engine should automatically evaluate against 5 GB (5120 MB) Starter limit");
        assertEquals(5120.0, budget.volumeLimitMb());

        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[24]);
        svc.executeAtomicReplacement(
            new BigDecimal("0.2200"), new BigDecimal("18.00"), new BigDecimal("4500.00"),
            "tidb", msg -> {}, (writer, audit) -> writer.writeBatch("INSERT INTO orders VALUES (?)", rows, DatasetPersistenceService.ORDERS_SQL_TYPES)
        );
        assertTrue(executedSqls.contains("DELETE FROM orders LIMIT 10000"));
        assertTrue(executedSqls.contains("BATCH:1"));
    }

    @Test
    void tidbSchemaScriptContainsAllTablesWithoutStoredProcedures() throws Exception {
        Path tidbSql = Path.of("..", "database", "tidb_schema_and_indexes.sql").toAbsolutePath().normalize();
        String content = Files.readString(tidbSql);
        assertFalse(content.toUpperCase().contains("CREATE PROCEDURE"), "TiDB Cloud Starter does not support stored procedures");
        assertFalse(content.toUpperCase().contains("DELIMITER"), "TiDB SQL scripts must not use DELIMITER");
        for (String tbl : List.of(
            "customers", "stores", "riders", "promotions", "experiment_assignments",
            "rider_costs", "packaging_costs", "orders", "refunds", "store_night_costs",
            "import_runs", "data_quality_logs"
        )) {
            assertTrue(content.contains("CREATE TABLE IF NOT EXISTS " + tbl), "Missing table " + tbl);
        }
    }

    private void writeMinimalDataset(Path dir) throws Exception {
        Files.writeString(dir.resolve("cost_sheet.json"), """
            {
              "gross_margin_on_goods": 0.22,
              "packaging_cost_per_order": 18,
              "night_store_cost_per_store_per_night_inr": 4500,
              "notes": "test"
            }
            """);
        StringBuilder riderCosts = new StringBuilder("hour,rider_cost_per_order\n");
        for (int h = 0; h < 24; h++) {
            riderCosts.append(h).append(",55\n");
        }
        Files.writeString(dir.resolve("cost_rider_by_hour.csv"), riderCosts.toString());
        Files.writeString(dir.resolve("stores.csv"), "store_id,city,night_enabled\nSBLR01,Bengaluru,true\n");
        Files.writeString(dir.resolve("riders.csv"), "rider_id,city\nR001,Bengaluru\n");
        Files.writeString(dir.resolve("customers.csv"), "customer_id,city,signup_date\nC001,Bengaluru,2026-08-01\n");
        Files.writeString(dir.resolve("experiment_assignment.csv"), "customer_id,experiment_group,assigned_at\nC001,free_delivery,2026-09-28\n");
        Files.writeString(dir.resolve("orders.csv"),
            "order_id,customer_id,store_id,rider_id,city,created_at,source_system,status,gmv,discount,delivery_fee,promo_code,promised_minutes,delivered_minutes,is_test\n" +
            "O0000001,C001,SBLR01,R001,Bengaluru,2026-10-01 00:30:00,ist_primary,DELIVERED,500,0,0,,20,18,false\n"
        );
    }
}
