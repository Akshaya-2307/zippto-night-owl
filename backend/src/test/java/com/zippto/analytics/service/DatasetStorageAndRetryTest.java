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
