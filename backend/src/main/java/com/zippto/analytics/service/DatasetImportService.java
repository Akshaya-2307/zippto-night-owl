package com.zippto.analytics.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zippto.analytics.cleaning.DataCleaningRules;
import com.zippto.analytics.entity.ImportRunEntity;
import com.zippto.analytics.exception.DatabaseStorageFullException;
import com.zippto.analytics.repository.ImportRunRepository;
import com.zippto.analytics.service.DatasetPersistenceService.AuditLogRow;
import com.zippto.analytics.service.DatasetPersistenceService.BatchWriter;
import com.zippto.analytics.service.DatasetPersistenceService.CompressionMigrationReport;
import com.zippto.analytics.service.DatasetPersistenceService.StorageBudgetReport;
import com.zippto.analytics.service.DatasetPersistenceService.StorageOptimizationResult;
import jakarta.annotation.PostConstruct;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Low-heap streaming staged CSV/JSON validation & ingestion service (~340k raw order rows).
 * Pass 1 streams files line-by-line to validate headers, data types, deduplication, and FKs
 * using compact primitive-backed slots (~45 MB peak) BEFORE touching MySQL tables.
 * Pass 2 streams 1,000-row batches inside a single atomic transaction.
 */
@Service
public class DatasetImportService {

    private static final Logger log = LoggerFactory.getLogger(DatasetImportService.class);
    private static final int BATCH_SIZE = DatasetPersistenceService.BATCH_SIZE;

    private static final List<String> REQUIRED_FILES = List.of(
        "cost_sheet.json",
        "cost_rider_by_hour.csv",
        "stores.csv",
        "riders.csv",
        "customers.csv",
        "experiment_assignment.csv",
        "orders.csv"
    );

    private static final Set<String> VALID_PROMOS = Set.of("SAVE15", "NIGHT15");

    private static final byte STATUS_DELIVERED = 0;
    private static final byte STATUS_CANCELLED = 1;
    private static final byte STATUS_REFUNDED = 2;

    private final DatasetPersistenceService persistenceService;
    private final ImportRunRepository importRunRepo;
    private final ObjectMapper objectMapper;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger progressPct = new AtomicInteger(0);
    private final AtomicReference<String> currentStage = new AtomicReference<>("IDLE");
    private AnalyticsCacheService analyticsCache;

    @Value("${zippto.dataset.dir:../../data/extracted}")
    private String datasetDir;

    @Value("${zippto.mysql.volume-limit-mb:0}")
    private double mysqlVolumeLimitMb;

    public DatasetImportService(
        DatasetPersistenceService persistenceService,
        ImportRunRepository importRunRepo,
        ObjectMapper objectMapper
    ) {
        this.persistenceService = persistenceService;
        this.importRunRepo = importRunRepo;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    void setAnalyticsCache(AnalyticsCacheService analyticsCache) {
        this.analyticsCache = analyticsCache;
    }

    public boolean isRunning() {
        return running.get();
    }

    @PostConstruct
    void initDatasetDirectory() {
        try {
            Path dir = ensureDatasetDirectory();
            log.info("Zippto dataset directory ready: {}", dir);
        } catch (Exception ex) {
            log.warn("Could not pre-create dataset directory at startup ({}): {}", getConfiguredDatasetPath(), ex.getMessage());
        }
    }

    public Path getConfiguredDatasetPath() {
        String configured = (datasetDir == null || datasetDir.isBlank()) ? "../../data/extracted" : datasetDir.trim();
        return Path.of(configured).toAbsolutePath().normalize();
    }

    public Path ensureDatasetDirectory() {
        Path dir = getConfiguredDatasetPath();
        try {
            Files.createDirectories(dir);
            if (!Files.isDirectory(dir)) {
                throw new IllegalStateException("Dataset path exists but is not a directory: " + dir);
            }
            Path probe = Files.createTempFile(dir, ".zippto-probe-", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException ex) {
            throw new IllegalStateException(
                "Unable to create or write dataset directory '" + dir + "' (ZIPPTO_DATASET_DIR). " +
                "Attach a writable Railway Volume (for example mounted at /data with ZIPPTO_DATASET_DIR=/data/extracted) " +
                "or point ZIPPTO_DATASET_DIR to a writable path. Cause: " + ex.getMessage(),
                ex
            );
        }
        return dir;
    }

    public Map<String, Object> getLatestStatus() {
        Map<String, Object> resp = new LinkedHashMap<>();
        boolean inProgress = running.get();
        Path configuredDir = getConfiguredDatasetPath();
        resp.put("inProgress", inProgress);
        resp.put("progressPct", inProgress ? progressPct.get() : 100);
        resp.put("currentStage", inProgress ? currentStage.get() : "IDLE");
        resp.put("datasetDir", configuredDir.toString());
        resp.put("datasetDirExists", Files.isDirectory(configuredDir));

        Optional<ImportRunEntity> latest = importRunRepo.findTopByOrderByStartedAtDesc();
        if (latest.isPresent()) {
            ImportRunEntity r = latest.get();
            resp.put("runId", r.getRunId());
            resp.put("status", r.getStatus());
            resp.put("startedAt", r.getStartedAt());
            resp.put("completedAt", r.getCompletedAt());
            resp.put("rawRowCount", r.getRawRowCount());
            resp.put("utcRawRowCount", r.getUtcRawRowCount());
            resp.put("duplicateRowsRemoved", r.getDuplicateRowsRemoved());
            resp.put("testRowsRemoved", r.getTestRowsRemoved());
            resp.put("cancelledOrdersCount", r.getCancelledOrdersCount());
            resp.put("refundRowsLoaded", r.getRefundRowsLoaded());
            resp.put("cleanedDeliveredCount", r.getCleanedDeliveredCount());
            resp.put("cityCorrectionsCount", r.getCityCorrectionsCount());
            resp.put("invalidRecordsCount", r.getInvalidRecordsCount());
            resp.put("message", r.getMessage());
            if (!inProgress && "FAILED".equals(r.getStatus())) {
                resp.put("progressPct", 0);
            }
        } else {
            resp.put("status", "NOT_IMPORTED");
            resp.put("progressPct", inProgress ? progressPct.get() : 0);
            resp.put("message", "No dataset import has been executed yet.");
        }
        return resp;
    }

    public List<Map<String, Object>> getImportHistory() {
        return importRunRepo.findTop20ByOrderByStartedAtDesc().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("runId", r.getRunId());
            m.put("status", r.getStatus());
            m.put("startedAt", r.getStartedAt());
            m.put("completedAt", r.getCompletedAt());
            m.put("rawRowCount", r.getRawRowCount());
            m.put("utcRawRowCount", r.getUtcRawRowCount());
            m.put("duplicateRowsRemoved", r.getDuplicateRowsRemoved());
            m.put("testRowsRemoved", r.getTestRowsRemoved());
            m.put("cancelledOrdersCount", r.getCancelledOrdersCount());
            m.put("refundRowsLoaded", r.getRefundRowsLoaded());
            m.put("cleanedDeliveredCount", r.getCleanedDeliveredCount());
            m.put("cityCorrectionsCount", r.getCityCorrectionsCount());
            m.put("invalidRecordsCount", r.getInvalidRecordsCount());
            m.put("message", r.getMessage());
            return m;
        }).toList();
    }

    public Map<String, Object> inspectStorageAndBudget() {
        Map<String, Object> snap = persistenceService.inspectStorageSnapshot();
        StorageBudgetReport budget = persistenceService.assessPreImportStorageBudget(
            325642, 10005, 42000, mysqlVolumeLimitMb
        );
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("snapshot", snap);
        out.put("budget", budget);
        out.put("allowImport", !budget.available() || budget.fitsWithinLimit());
        out.put("volumeLimitMb", mysqlVolumeLimitMb);
        return out;
    }

    public CompressionMigrationReport optimizeStorageWithBackupConfirmation(boolean backupConfirmed) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("An import or storage maintenance job is already running.");
        }
        try {
            CompressionMigrationReport rep = persistenceService.convertPopulatedTablesToKeyBlockSize4(mysqlVolumeLimitMb, backupConfirmed);
            if (analyticsCache != null) analyticsCache.invalidateAll();
            return rep;
        } finally {
            running.set(false);
        }
    }

    public Map<String, Object> importFromConfiguredDirectory() {
        return importFromDirectory(ensureDatasetDirectory());
    }

    public Map<String, Object> importFromDirectory(Path dir) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("An import job is already running. Please wait for it to finish.");
        }

        String runId = "RUN-" + System.currentTimeMillis();
        progressPct.set(5);
        currentStage.set("VALIDATING_FILES");

        ImportRunEntity run = new ImportRunEntity();
        run.setRunId(runId);
        run.setStatus("RUNNING");
        run.setStartedAt(LocalDateTime.now());
        run.setMessage("Staging & validating dataset files in " + dir.getFileName());
        importRunRepo.save(run);

        try {
            // 1. Validate directory and all required files BEFORE touching existing database records
            validateDirectoryAndFiles(dir);

            progressPct.set(12);
            currentStage.set("VALIDATING_COST_SHEET");

            JsonNode costSheet = objectMapper.readTree(dir.resolve("cost_sheet.json").toFile());
            BigDecimal grossMargin = requireJsonDecimal(costSheet, "gross_margin_on_goods");
            BigDecimal packagingCost = requireJsonDecimal(costSheet, "packaging_cost_per_order");
            BigDecimal nightStoreCost = requireJsonDecimal(costSheet, "night_store_cost_per_store_per_night_inr");
            String notes = costSheet.path("notes").asText("");

            // 2. Validate dimensions via streaming (only compact ID sets kept for FK validation)
            progressPct.set(20);
            currentStage.set("STAGING_DIMENSIONS");

            validateRiderCosts(dir.resolve("cost_rider_by_hour.csv"));
            StoreDimensionMeta storeMeta = validateStores(dir.resolve("stores.csv"));
            Set<String> validRiders = validateRiders(dir.resolve("riders.csv"));
            Set<String> validCustomers = validateCustomers(dir.resolve("customers.csv"));
            validateExperimentAssignments(dir.resolve("experiment_assignment.csv"), validCustomers);

            // 3. Stream & validate orders.csv in compact memory slots (deduplication + refund linking)
            progressPct.set(35);
            currentStage.set("CLEANING_ORDERS");

            CleaningSummary summary = validateAndIndexOrders(
                dir.resolve("orders.csv"),
                validCustomers,
                storeMeta.storeCityMap().keySet(),
                validRiders
            );

            int customerCount = validCustomers.size();

            // Release FK sets immediately before database persistence
            validCustomers.clear();
            validRiders.clear();

            if (summary.cleanedDeliveredCount == 0) {
                throw new IllegalArgumentException("Validation failed: 0 valid delivered orders found in orders.csv.");
            }
            if (summary.rawRowCount > 0 && (double) summary.invalidRecordsCount / summary.rawRowCount > 0.15) {
                throw new IllegalArgumentException(String.format(
                    "Validation aborted: %d of %d rows (%.1f%%) were invalid. Existing database data was preserved.",
                    summary.invalidRecordsCount, summary.rawRowCount, (summary.invalidRecordsCount * 100.0) / summary.rawRowCount
                ));
            }

            int nightsCovered = (int) (ChronoUnit.DAYS.between(DataCleaningRules.LAUNCH_IST.toLocalDate(), summary.maxPostLaunchDate) + 1);
            List<Object[]> storeNightRows = buildStoreNightCostRows(
                storeMeta.nightEnabledStores(),
                storeMeta.storeCityMap(),
                nightStoreCost,
                summary.maxPostLaunchDate,
                summary.storeNightOrderCounts
            );
            List<AuditLogRow> auditLogs = buildAuditLogs(
                runId, summary, storeNightRows.size(), nightsCovered, storeMeta.nightEnabledStores().size()
            );

            // 4. Optimize MySQL indexes/empty tables without data loss, check storage budget, then persist atomically
            progressPct.set(62);
            currentStage.set("CHECKING_MYSQL_STORAGE");

            StorageOptimizationResult opt = persistenceService.optimizeSchemaForStorageWithoutDataLoss();
            if (!opt.droppedRedundantIndexes().isEmpty() || !opt.compressedEmptyTables().isEmpty()) {
                log.info("Dataset import {} storage optimization: droppedRedundantIndexes={}, compressedEmptyTables={}",
                    runId, opt.droppedRedundantIndexes(), opt.compressedEmptyTables());
            }

            StorageBudgetReport budget = persistenceService.assessPreImportStorageBudget(
                summary.dedupOrders.size(),
                summary.dedupRefunds.size(),
                customerCount,
                mysqlVolumeLimitMb
            );
            if (budget.available()) {
                log.info("Dataset import {} storage budget: {}", runId, budget.summary());
                if (mysqlVolumeLimitMb > 0 && !budget.fitsWithinLimit()) {
                    throw new DatabaseStorageFullException(budget.summary(), null);
                }
            }

            progressPct.set(65);
            currentStage.set("PERSISTING_TRANSACTIONALLY");

            persistenceService.executeAtomicReplacement(
                grossMargin,
                packagingCost,
                nightStoreCost,
                notes,
                stageMsg -> {
                    currentStage.set(stageMsg);
                    progressPct.set(Math.min(95, progressPct.get() + 5));
                },
                (writer, auditWriter) -> {
                    currentStage.set("Persisting dimensions (stores, riders, customers, experiment)");
                    streamRiderCostsToDb(dir.resolve("cost_rider_by_hour.csv"), writer);
                    streamStoresToDb(dir.resolve("stores.csv"), writer);
                    streamRidersToDb(dir.resolve("riders.csv"), writer);
                    streamCustomersToDb(dir.resolve("customers.csv"), writer);
                    streamExperimentAssignmentsToDb(dir.resolve("experiment_assignment.csv"), writer);

                    currentStage.set("Persisting cleaned orders & refunds");
                    streamOrdersAndRefundsToDb(dir.resolve("orders.csv"), summary, writer);

                    summary.dedupOrders.clear();
                    summary.dedupRefunds.clear();

                    currentStage.set("Persisting store-night grid & audit logs");
                    writer.writeBatch(
                        "INSERT INTO store_night_costs (store_id, operating_date, city, night_cost_inr, order_count) VALUES (?, ?, ?, ?, ?)",
                        storeNightRows
                    );
                    for (AuditLogRow audit : auditLogs) {
                        auditWriter.accept(audit);
                    }
                }
            );

            progressPct.set(100);
            currentStage.set("COMPLETED");

            run.setStatus("COMPLETED");
            run.setCompletedAt(LocalDateTime.now());
            run.setRawRowCount(summary.rawRowCount);
            run.setUtcRawRowCount(summary.utcRawRowCount);
            run.setDuplicateRowsRemoved(summary.duplicateRowsRemoved);
            run.setTestRowsRemoved(summary.testRowsDeduped);
            run.setCancelledOrdersCount(summary.cancelledOrdersCount);
            run.setRefundRowsLoaded(summary.refundRowsLoaded);
            run.setCleanedDeliveredCount(summary.cleanedDeliveredCount);
            run.setCityCorrectionsCount(summary.cityCorrectionsCount);
            run.setInvalidRecordsCount(summary.invalidRecordsCount);
            run.setMessage(String.format(
                "Imported %d cleaned delivered orders (%d night, %d day post-launch), %d refunds, %d cancelled, %d store-nights.",
                summary.cleanedDeliveredCount, summary.postLaunchNightCount, summary.postLaunchDayCount,
                summary.refundRowsLoaded, summary.cancelledOrdersCount, storeNightRows.size()
            ));
            importRunRepo.save(run);
            if (analyticsCache != null) {
                analyticsCache.invalidateAll();
            }

            Runtime rt = Runtime.getRuntime();
            long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            long maxMb = rt.maxMemory() / (1024 * 1024);
            log.info("Dataset import {} completed: {} | heap={}MB/{}MB", runId, run.getMessage(), usedMb, maxMb);
            running.set(false);
            return getLatestStatus();

        } catch (DatabaseStorageFullException storageEx) {
            log.error("Dataset import {} aborted due to MySQL storage limit: {}", runId, storageEx.getMessage());
            markFailed(run, storageEx.getMessage());
            throw storageEx;
        } catch (IllegalArgumentException ex) {
            log.warn("Dataset import {} rejected during validation: {}", runId, ex.getMessage());
            markFailed(run, ex.getMessage());
            throw ex;
        } catch (OutOfMemoryError oom) {
            Runtime rt = Runtime.getRuntime();
            long maxMb = rt.maxMemory() / (1024 * 1024);
            log.error("Dataset import {} exhausted JVM heap (max={}MB)", runId, maxMb, oom);
            try {
                markFailed(run, "Ingestion exceeded available server memory (max heap " + maxMb + " MB). Existing dataset was preserved.");
            } catch (Throwable ignored) {}
            throw oom;
        } catch (Exception ex) {
            log.error("Dataset import {} failed", runId, ex);
            if (DatabaseStorageFullException.isStorageFullError(ex)) {
                String storageMsg = String.format(
                    "MySQL storage limit reached (Error 1114: table 'orders' is full) at %d%% progress (%s). " +
                    "The transaction rolled back safely with zero duplicate records and existing production data preserved. " +
                    "Resize the Railway MySQL volume to at least 2 GB (Settings -> Volumes) and/or purge old binary logs before retrying.",
                    progressPct.get(), currentStage.get()
                );
                markFailed(run, storageMsg);
                throw new DatabaseStorageFullException(storageMsg, ex);
            }
            markFailed(run, "Import failed without modifying production dataset: " + ex.getMessage());
            throw new IllegalStateException("Dataset import failed: " + ex.getMessage(), ex);
        } finally {
            running.set(false);
        }
    }

    private void markFailed(ImportRunEntity run, String message) {
        progressPct.set(0);
        currentStage.set("FAILED");
        run.setStatus("FAILED");
        run.setCompletedAt(LocalDateTime.now());
        run.setMessage(message);
        try {
            importRunRepo.save(run);
            if (analyticsCache != null) {
                analyticsCache.invalidateAll();
            }
        } catch (Exception saveEx) {
            log.warn("Could not persist FAILED import run status to MySQL (storage may be full): {}", saveEx.getMessage());
        }
    }

    private void validateDirectoryAndFiles(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            throw new IllegalArgumentException(
                "Dataset directory cannot be created or accessed: " + dir + " (" + ex.getMessage() + ")"
            );
        }
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("Dataset path is not a directory: " + dir);
        }
        List<String> missing = new ArrayList<>();
        for (String f : REQUIRED_FILES) {
            Path p = dir.resolve(f);
            if (!Files.isRegularFile(p) || !Files.isReadable(p)) {
                missing.add(f);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(
                "Missing required dataset files in '" + dir + "': " + String.join(", ", missing) +
                ". Upload the dataset ZIP first or copy the extracted CSV/JSON files into ZIPPTO_DATASET_DIR."
            );
        }
    }

    private BigDecimal requireJsonDecimal(JsonNode node, String field) {
        JsonNode val = node.get(field);
        if (val == null || !val.isNumber()) {
            throw new IllegalArgumentException("cost_sheet.json is missing numeric field '" + field + "'.");
        }
        return val.decimalValue();
    }

    private CSVFormat csvFormat() {
        return CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setIgnoreSurroundingSpaces(true).build();
    }

    private void validateHeaders(CSVParser parser, String filename, List<String> requiredHeaders) {
        Map<String, Integer> headerMap = parser.getHeaderMap();
        if (headerMap == null || headerMap.isEmpty()) {
            throw new IllegalArgumentException(filename + " has no CSV header row.");
        }
        List<String> missing = requiredHeaders.stream()
            .filter(h -> !headerMap.containsKey(h))
            .toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(filename + " is missing required CSV header(s): " + String.join(", ", missing));
        }
    }

    private void validateRiderCosts(Path path) throws IOException {
        Set<Integer> seenHours = new HashSet<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "cost_rider_by_hour.csv", List.of("hour", "rider_cost_per_order"));
            for (CSVRecord rec : parser) {
                try {
                    int hour = Integer.parseInt(rec.get("hour").trim());
                    if (hour < 0 || hour > 23) throw new IllegalArgumentException("Invalid hour " + hour);
                    new BigDecimal(rec.get("rider_cost_per_order").trim());
                    seenHours.add(hour);
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in cost_rider_by_hour.csv: " + ex.getMessage());
                }
            }
        }
        if (seenHours.size() < 24) {
            throw new IllegalArgumentException("cost_rider_by_hour.csv must cover all 24 hours (0-23); found " + seenHours.size());
        }
    }

    private record StoreDimensionMeta(List<String> nightEnabledStores, Map<String, String> storeCityMap) {}

    private StoreDimensionMeta validateStores(Path path) throws IOException {
        List<String> nightStores = new ArrayList<>();
        Map<String, String> storeCityMap = new LinkedHashMap<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "stores.csv", List.of("store_id", "city", "night_enabled"));
            for (CSVRecord rec : parser) {
                try {
                    String id = requireNonBlank(rec.get("store_id"), "store_id");
                    String city = DataCleaningRules.normalizeCity(rec.get("city"));
                    boolean night = parseStrictBoolean(rec.get("night_enabled"), "night_enabled");
                    if (storeCityMap.putIfAbsent(id, city) == null && night) {
                        nightStores.add(id);
                    }
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in stores.csv: " + ex.getMessage());
                }
            }
        }
        if (storeCityMap.isEmpty()) throw new IllegalArgumentException("stores.csv contains no records.");
        return new StoreDimensionMeta(nightStores, storeCityMap);
    }

    private Set<String> validateRiders(Path path) throws IOException {
        Set<String> ids = new HashSet<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "riders.csv", List.of("rider_id", "city"));
            for (CSVRecord rec : parser) {
                try {
                    String id = requireNonBlank(rec.get("rider_id"), "rider_id");
                    DataCleaningRules.normalizeCity(rec.get("city"));
                    ids.add(id);
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in riders.csv: " + ex.getMessage());
                }
            }
        }
        if (ids.isEmpty()) throw new IllegalArgumentException("riders.csv contains no records.");
        return ids;
    }

    private Set<String> validateCustomers(Path path) throws IOException {
        Set<String> ids = new HashSet<>(50000);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "customers.csv", List.of("customer_id", "city", "signup_date"));
            for (CSVRecord rec : parser) {
                try {
                    String id = requireNonBlank(rec.get("customer_id"), "customer_id");
                    DataCleaningRules.normalizeCity(rec.get("city"));
                    LocalDate.parse(rec.get("signup_date").trim());
                    ids.add(id);
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in customers.csv: " + ex.getMessage());
                }
            }
        }
        if (ids.isEmpty()) throw new IllegalArgumentException("customers.csv contains no records.");
        return ids;
    }

    private void validateExperimentAssignments(Path path, Set<String> validCustomers) throws IOException {
        int count = 0;
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "experiment_assignment.csv", List.of("customer_id", "experiment_group", "assigned_at"));
            for (CSVRecord rec : parser) {
                try {
                    String cid = requireNonBlank(rec.get("customer_id"), "customer_id");
                    if (!validCustomers.contains(cid)) {
                        throw new IllegalArgumentException("Unknown customer_id '" + cid + "'");
                    }
                    String grp = rec.get("experiment_group").trim();
                    if (!"free_delivery".equals(grp) && !"control".equals(grp)) {
                        throw new IllegalArgumentException("Invalid experiment_group '" + grp + "'");
                    }
                    LocalDate.parse(rec.get("assigned_at").trim());
                    count++;
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in experiment_assignment.csv: " + ex.getMessage());
                }
            }
        }
        if (count == 0) throw new IllegalArgumentException("experiment_assignment.csv contains no records.");
    }

    /** Compact per-order deduplication metadata (avoids retaining 340k full ParsedOrder + Object[24] buffers). */
    private static final class OrderSlot {
        long winningLine;
        long gmvPaise;
        String rawCity;
        String sourceSystem;
        byte statusCode;
        boolean wasUtc;
        boolean isTest;
        boolean isNight;
        boolean isPostLaunch;
        boolean invalidRefOrStatus;
        boolean fullRefund;
        String postLaunchStoreDateKey;
        LocalDate postLaunchDate;
        boolean utcMisclassifiedNightDay;
    }

    private static final class CleaningSummary {
        int rawRowCount = 0;
        int utcRawRowCount = 0;
        int rawTestRows = 0;
        int testRowsDeduped = 0;
        int duplicateRowsRemoved = 0;
        int exactDuplicates = 0;
        int cityDiffDuplicates = 0;
        int sourceDiffDuplicates = 0;
        int bothDiffDuplicates = 0;
        int duplicateTestRows = 0;
        int cityCorrectionsCount = 0;
        int invalidRecordsCount = 0;
        int cleanedDeliveredCount = 0;
        int postLaunchNightCount = 0;
        int postLaunchDayCount = 0;
        int cancelledOrdersCount = 0;
        int refundRowsLoaded = 0;
        int utcMisclassifiedNightDay = 0;
        int refundDiffNightFlag = 0;
        int refundDiffLaunchFlag = 0;
        int orphanRefunds = 0;
        LocalDate maxPostLaunchDate = LocalDate.of(2026, 11, 22);
        Map<String, Integer> cityVariantCounts = new TreeMap<>();
        List<String> invalidSamples = new ArrayList<>();
        Map<String, Integer> storeNightOrderCounts = new HashMap<>();
        Map<String, OrderSlot> dedupOrders = new HashMap<>(16384);
        Map<String, OrderSlot> dedupRefunds = new HashMap<>(1024);

        void addInvalidSample(long recordNumber, String reason) {
            invalidRecordsCount++;
            if (invalidSamples.size() < 20) {
                invalidSamples.add("row " + recordNumber + ": " + reason);
            }
        }
    }

    private CleaningSummary validateAndIndexOrders(
        Path ordersPath,
        Set<String> validCustomers,
        Set<String> validStores,
        Set<String> validRiders
    ) throws IOException {
        CleaningSummary res = new CleaningSummary();

        List<String> requiredHeaders = List.of(
            "order_id", "customer_id", "store_id", "rider_id", "city",
            "created_at", "source_system", "status", "gmv", "discount",
            "delivery_fee", "promo_code", "promised_minutes", "delivered_minutes", "is_test"
        );

        try (BufferedReader br = Files.newBufferedReader(ordersPath, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "orders.csv", requiredHeaders);

            for (CSVRecord rec : parser) {
                res.rawRowCount++;
                if (res.rawRowCount % 50000 == 0) {
                    progressPct.set(Math.min(58, 35 + (res.rawRowCount / 50000) * 3));
                }

                try {
                    String rawCreatedAt = requireNonBlank(rec.get("created_at"), "created_at");
                    String sourceSystem = requireNonBlank(rec.get("source_system"), "source_system").intern();
                    boolean wasUtc = DataCleaningRules.isUtcTimestamp(rawCreatedAt, sourceSystem);
                    if (wasUtc) res.utcRawRowCount++;

                    String rawCity = rec.get("city").intern();
                    String canonicalCity = DataCleaningRules.normalizeCity(rawCity);
                    if (!canonicalCity.equals(rawCity)) {
                        res.cityCorrectionsCount++;
                        res.cityVariantCounts.merge(rawCity + " -> " + canonicalCity, 1, Integer::sum);
                    }

                    boolean isTest = parseStrictBoolean(rec.get("is_test"), "is_test");
                    if (isTest) res.rawTestRows++;

                    String orderId = requireNonBlank(rec.get("order_id"), "order_id");
                    String status = requireNonBlank(rec.get("status"), "status").toUpperCase(Locale.ROOT);
                    LocalDateTime ist = DataCleaningRules.parseToIst(rawCreatedAt, sourceSystem);

                    BigDecimal gmv = new BigDecimal(rec.get("gmv").trim());
                    new BigDecimal(rec.get("discount").trim());
                    new BigDecimal(rec.get("delivery_fee").trim());
                    if (!"REFUNDED".equals(status) && gmv.compareTo(BigDecimal.ZERO) < 0) {
                        throw new IllegalArgumentException("Negative GMV on non-refund order " + orderId);
                    }

                    String promoRaw = rec.get("promo_code").trim();
                    String promo = promoRaw.isEmpty() ? null : promoRaw.toUpperCase(Locale.ROOT);
                    if (promo != null && !VALID_PROMOS.contains(promo)) {
                        throw new IllegalArgumentException("Unknown promo_code '" + promo + "'");
                    }

                    Integer.parseInt(rec.get("promised_minutes").trim());
                    String delivMinStr = rec.get("delivered_minutes").trim();
                    if (!delivMinStr.isEmpty()) {
                        new BigDecimal(delivMinStr);
                    }

                    String customerId = requireNonBlank(rec.get("customer_id"), "customer_id");
                    String storeId = requireNonBlank(rec.get("store_id"), "store_id");
                    String riderId = requireNonBlank(rec.get("rider_id"), "rider_id");

                    byte statusCode;
                    if ("DELIVERED".equals(status)) {
                        statusCode = STATUS_DELIVERED;
                    } else if ("CANCELLED".equals(status)) {
                        statusCode = STATUS_CANCELLED;
                    } else if ("REFUNDED".equals(status)) {
                        statusCode = STATUS_REFUNDED;
                    } else {
                        res.addInvalidSample(rec.getRecordNumber(), "Unsupported status '" + status + "' on order " + orderId);
                        continue;
                    }

                    OrderSlot slot = new OrderSlot();
                    slot.winningLine = rec.getRecordNumber();
                    slot.gmvPaise = gmv.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValue();
                    slot.rawCity = rawCity;
                    slot.sourceSystem = sourceSystem;
                    slot.statusCode = statusCode;
                    slot.wasUtc = wasUtc;
                    slot.isTest = isTest;
                    slot.isNight = DataCleaningRules.isNightOrder(ist);
                    slot.isPostLaunch = DataCleaningRules.isPostLaunch(ist);
                    slot.invalidRefOrStatus = !isTest && statusCode != STATUS_REFUNDED
                        && (!validCustomers.contains(customerId) || !validStores.contains(storeId) || !validRiders.contains(riderId));

                    if (statusCode == STATUS_DELIVERED && !isTest && !slot.invalidRefOrStatus && slot.isPostLaunch) {
                        slot.postLaunchDate = ist.toLocalDate();
                        if (slot.isNight) {
                            slot.postLaunchStoreDateKey = (storeId + "|" + slot.postLaunchDate);
                        }
                        if (wasUtc && rawCreatedAt.length() >= 13) {
                            try {
                                int rawHour = Integer.parseInt(rawCreatedAt.substring(11, 13));
                                boolean rawNight = rawHour >= 0 && rawHour < 4;
                                if (rawNight != slot.isNight) slot.utcMisclassifiedNightDay = true;
                            } catch (NumberFormatException ignored) {}
                        }
                    }

                    Map<String, OrderSlot> bucket = statusCode == STATUS_REFUNDED ? res.dedupRefunds : res.dedupOrders;
                    OrderSlot existing = bucket.get(orderId);
                    if (existing != null) {
                        res.duplicateRowsRemoved++;
                        if (isTest) res.duplicateTestRows++;
                        boolean sameCity = existing.rawCity.equals(slot.rawCity);
                        boolean sameSrc = existing.sourceSystem.equals(slot.sourceSystem);
                        if (sameCity && sameSrc) res.exactDuplicates++;
                        else if (!sameCity && sameSrc) res.cityDiffDuplicates++;
                        else if (sameCity) res.sourceDiffDuplicates++;
                        else res.bothDiffDuplicates++;

                        // Prefer canonical 'app'/IST representation over 'legacy_pos'/UTC
                        if (existing.wasUtc && !slot.wasUtc) {
                            bucket.put(orderId, slot);
                        }
                    } else {
                        bucket.put(orderId, slot);
                    }
                } catch (Exception ex) {
                    res.addInvalidSample(rec.getRecordNumber(), ex.getMessage());
                }
            }
        }

        LocalDate maxDate = null;
        Iterator<Map.Entry<String, OrderSlot>> orderIt = res.dedupOrders.entrySet().iterator();
        while (orderIt.hasNext()) {
            Map.Entry<String, OrderSlot> entry = orderIt.next();
            OrderSlot slot = entry.getValue();
            if (slot.isTest) {
                res.testRowsDeduped++;
                orderIt.remove();
                continue;
            }
            if (slot.invalidRefOrStatus) {
                res.addInvalidSample(slot.winningLine, "Foreign key mismatch on order " + entry.getKey());
                orderIt.remove();
                continue;
            }
            if (slot.statusCode == STATUS_DELIVERED) {
                res.cleanedDeliveredCount++;
                if (slot.isPostLaunch) {
                    if (slot.isNight) {
                        res.postLaunchNightCount++;
                        if (slot.postLaunchStoreDateKey != null) {
                            res.storeNightOrderCounts.merge(slot.postLaunchStoreDateKey, 1, Integer::sum);
                        }
                    } else {
                        res.postLaunchDayCount++;
                    }
                    if (slot.postLaunchDate != null && (maxDate == null || slot.postLaunchDate.isAfter(maxDate))) {
                        maxDate = slot.postLaunchDate;
                    }
                    if (slot.utcMisclassifiedNightDay) res.utcMisclassifiedNightDay++;
                }
            } else {
                res.cancelledOrdersCount++;
            }
        }
        if (maxDate != null) {
            res.maxPostLaunchDate = maxDate;
        }

        Set<String> seenRefundParents = new HashSet<>();
        Iterator<Map.Entry<String, OrderSlot>> refIt = res.dedupRefunds.entrySet().iterator();
        while (refIt.hasNext()) {
            Map.Entry<String, OrderSlot> entry = refIt.next();
            String rfId = entry.getKey();
            OrderSlot rf = entry.getValue();
            if (rf.isTest) {
                res.testRowsDeduped++;
                refIt.remove();
                continue;
            }
            String parentId = DataCleaningRules.stripRefundSuffix(rfId);
            OrderSlot parent = res.dedupOrders.get(parentId);
            if (parent == null || parent.statusCode != STATUS_DELIVERED) {
                res.orphanRefunds++;
                res.addInvalidSample(rf.winningLine, "Orphan refund " + rfId);
                refIt.remove();
                continue;
            }
            if (!seenRefundParents.add(parentId)) {
                res.addInvalidSample(rf.winningLine, "Duplicate refund for parent order " + parentId);
                refIt.remove();
                continue;
            }
            long amountPaise = Math.abs(rf.gmvPaise);
            if (amountPaise <= 0) {
                res.addInvalidSample(rf.winningLine, "Non-positive refund amount on " + rfId);
                refIt.remove();
                continue;
            }
            if (rf.isNight != parent.isNight) res.refundDiffNightFlag++;
            if (rf.isPostLaunch != parent.isPostLaunch) res.refundDiffLaunchFlag++;
            rf.fullRefund = Math.abs(amountPaise - parent.gmvPaise) < 2;
            res.refundRowsLoaded++;
        }

        return res;
    }

    private void streamRiderCostsToDb(Path path, BatchWriter writer) throws IOException {
        String sql = "INSERT INTO rider_costs (hour, rider_cost_per_order) VALUES (?, ?)";
        Set<Integer> seen = new HashSet<>();
        List<Object[]> batch = new ArrayList<>(24);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                int hour = Integer.parseInt(rec.get("hour").trim());
                if (seen.add(hour)) {
                    batch.add(new Object[]{hour, new BigDecimal(rec.get("rider_cost_per_order").trim())});
                }
            }
        }
        writer.writeBatch(sql, batch);
    }

    private void streamStoresToDb(Path path, BatchWriter writer) throws IOException {
        String sql = "INSERT INTO stores (store_id, city, night_enabled) VALUES (?, ?, ?)";
        Set<String> seen = new HashSet<>();
        List<Object[]> batch = new ArrayList<>(64);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                String id = requireNonBlank(rec.get("store_id"), "store_id");
                if (seen.add(id)) {
                    String city = DataCleaningRules.normalizeCity(rec.get("city"));
                    boolean night = parseStrictBoolean(rec.get("night_enabled"), "night_enabled");
                    batch.add(new Object[]{id, city, night ? 1 : 0});
                }
            }
        }
        writer.writeBatch(sql, batch);
    }

    private void streamRidersToDb(Path path, BatchWriter writer) throws IOException {
        String sql = "INSERT INTO riders (rider_id, city) VALUES (?, ?)";
        Set<String> seen = new HashSet<>();
        List<Object[]> batch = new ArrayList<>(BATCH_SIZE);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                String id = requireNonBlank(rec.get("rider_id"), "rider_id");
                if (seen.add(id)) {
                    String city = DataCleaningRules.normalizeCity(rec.get("city"));
                    batch.add(new Object[]{id, city});
                    if (batch.size() >= BATCH_SIZE) {
                        writer.writeBatch(sql, batch);
                        batch.clear();
                    }
                }
            }
        }
        if (!batch.isEmpty()) writer.writeBatch(sql, batch);
    }

    private void streamCustomersToDb(Path path, BatchWriter writer) throws IOException {
        String sql = "INSERT INTO customers (customer_id, city, signup_date) VALUES (?, ?, ?)";
        Set<String> seen = new HashSet<>(50000);
        List<Object[]> batch = new ArrayList<>(BATCH_SIZE);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                String id = requireNonBlank(rec.get("customer_id"), "customer_id");
                if (seen.add(id)) {
                    String city = DataCleaningRules.normalizeCity(rec.get("city"));
                    LocalDate signup = LocalDate.parse(rec.get("signup_date").trim());
                    batch.add(new Object[]{id, city, Date.valueOf(signup)});
                    if (batch.size() >= BATCH_SIZE) {
                        writer.writeBatch(sql, batch, DatasetPersistenceService.CUSTOMERS_SQL_TYPES);
                        batch.clear();
                    }
                }
            }
        }
        if (!batch.isEmpty()) writer.writeBatch(sql, batch, DatasetPersistenceService.CUSTOMERS_SQL_TYPES);
    }

    private void streamExperimentAssignmentsToDb(Path path, BatchWriter writer) throws IOException {
        String sql = "INSERT INTO experiment_assignments (customer_id, experiment_group, assigned_at) VALUES (?, ?, ?)";
        Set<String> seen = new HashSet<>(50000);
        List<Object[]> batch = new ArrayList<>(BATCH_SIZE);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                String cid = requireNonBlank(rec.get("customer_id"), "customer_id");
                if (seen.add(cid)) {
                    String grp = rec.get("experiment_group").trim();
                    LocalDate assignedAt = LocalDate.parse(rec.get("assigned_at").trim());
                    batch.add(new Object[]{cid, grp, Date.valueOf(assignedAt)});
                    if (batch.size() >= BATCH_SIZE) {
                        writer.writeBatch(sql, batch, DatasetPersistenceService.EXPERIMENT_SQL_TYPES);
                        batch.clear();
                    }
                }
            }
        }
        if (!batch.isEmpty()) writer.writeBatch(sql, batch, DatasetPersistenceService.EXPERIMENT_SQL_TYPES);
    }

    private void streamOrdersAndRefundsToDb(Path ordersPath, CleaningSummary summary, BatchWriter writer) throws IOException {
        streamOrdersOnlyToDb(ordersPath, summary, writer);
        streamRefundsOnlyToDb(ordersPath, summary, writer);
    }

    private void streamOrdersOnlyToDb(Path ordersPath, CleaningSummary summary, BatchWriter writer) throws IOException {
        String orderSql = """
            INSERT INTO orders (
                order_id, customer_id, store_id, rider_id, city, raw_city,
                created_at_ist, original_created_at, source_system, was_utc,
                status, gmv, discount, delivery_fee, promo_code,
                promised_minutes, delivered_minutes, operating_date, order_hour,
                hour_band, week_number, is_night, is_post_launch, is_on_time
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """;

        List<Object[]> orderBatch = new ArrayList<>(BATCH_SIZE);
        int processed = 0;

        try (BufferedReader br = Files.newBufferedReader(ordersPath, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                String orderId = rec.get("order_id");
                if (orderId == null || orderId.isBlank()) continue;
                orderId = orderId.trim();

                String statusRaw = rec.get("status");
                if (statusRaw == null || statusRaw.isBlank()) continue;
                if ("REFUNDED".equalsIgnoreCase(statusRaw.trim())) continue;

                OrderSlot slot = summary.dedupOrders.get(orderId);
                if (slot == null || slot.winningLine != rec.getRecordNumber()) {
                    continue;
                }

                String rawCreatedAt = rec.get("created_at").trim();
                String sourceSystem = slot.sourceSystem;
                LocalDateTime ist = DataCleaningRules.parseToIst(rawCreatedAt, sourceSystem);

                String rawCity = slot.rawCity;
                String canonicalCity = DataCleaningRules.normalizeCity(rawCity);
                BigDecimal gmv = new BigDecimal(rec.get("gmv").trim());
                BigDecimal discount = new BigDecimal(rec.get("discount").trim());
                BigDecimal deliveryFee = new BigDecimal(rec.get("delivery_fee").trim());
                String promoRaw = rec.get("promo_code").trim();
                String promo = promoRaw.isEmpty() ? null : promoRaw.toUpperCase(Locale.ROOT);
                int promisedMinutes = Integer.parseInt(rec.get("promised_minutes").trim());
                String delivMinStr = rec.get("delivered_minutes").trim();
                BigDecimal deliveredMinutes = delivMinStr.isEmpty() ? null : new BigDecimal(delivMinStr);

                LocalDate operatingDate = ist.toLocalDate();
                int orderHour = ist.getHour();
                String hourBand = DataCleaningRules.computeHourBand(orderHour);
                int weekNumber = DataCleaningRules.computeWeekNumber(operatingDate);
                Integer isOnTime = null;
                if (slot.statusCode == STATUS_DELIVERED && deliveredMinutes != null) {
                    isOnTime = deliveredMinutes.compareTo(BigDecimal.valueOf(promisedMinutes)) <= 0 ? 1 : 0;
                }

                orderBatch.add(new Object[]{
                    orderId,
                    rec.get("customer_id").trim(),
                    rec.get("store_id").trim(),
                    rec.get("rider_id").trim(),
                    canonicalCity,
                    rawCity,
                    Timestamp.valueOf(ist),
                    rawCreatedAt,
                    sourceSystem,
                    slot.wasUtc ? 1 : 0,
                    statusRaw.trim().toUpperCase(Locale.ROOT),
                    gmv,
                    discount,
                    deliveryFee,
                    promo,
                    promisedMinutes,
                    deliveredMinutes,
                    Date.valueOf(operatingDate),
                    orderHour,
                    hourBand,
                    weekNumber,
                    slot.isNight ? 1 : 0,
                    slot.isPostLaunch ? 1 : 0,
                    isOnTime
                });

                processed++;
                if (orderBatch.size() >= BATCH_SIZE) {
                    writer.writeBatch(orderSql, orderBatch, DatasetPersistenceService.ORDERS_SQL_TYPES);
                    orderBatch.clear();
                    progressPct.set(Math.min(90, 70 + (processed / 18000)));
                }
            }
        }

        if (!orderBatch.isEmpty()) {
            writer.writeBatch(orderSql, orderBatch, DatasetPersistenceService.ORDERS_SQL_TYPES);
            orderBatch.clear();
        }
    }

    private void streamRefundsOnlyToDb(Path ordersPath, CleaningSummary summary, BatchWriter writer) throws IOException {
        if (summary.dedupRefunds.isEmpty()) return;

        String refundSql =
            "INSERT INTO refunds (refund_id, order_id, refunded_at_ist, source_system, was_utc, refund_amount, is_full_refund) VALUES (?, ?, ?, ?, ?, ?, ?)";
        List<Object[]> refundBatch = new ArrayList<>(BATCH_SIZE);

        try (BufferedReader br = Files.newBufferedReader(ordersPath, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            for (CSVRecord rec : parser) {
                String orderId = rec.get("order_id");
                if (orderId == null || orderId.isBlank()) continue;
                orderId = orderId.trim();

                String statusRaw = rec.get("status");
                if (statusRaw == null || !"REFUNDED".equalsIgnoreCase(statusRaw.trim())) continue;

                OrderSlot slot = summary.dedupRefunds.get(orderId);
                if (slot == null || slot.winningLine != rec.getRecordNumber()) {
                    continue;
                }

                String rawCreatedAt = rec.get("created_at").trim();
                String sourceSystem = slot.sourceSystem;
                LocalDateTime ist = DataCleaningRules.parseToIst(rawCreatedAt, sourceSystem);
                String parentId = DataCleaningRules.stripRefundSuffix(orderId);
                BigDecimal amount = new BigDecimal(rec.get("gmv").trim()).abs();

                refundBatch.add(new Object[]{
                    orderId, parentId, Timestamp.valueOf(ist),
                    sourceSystem, slot.wasUtc ? 1 : 0, amount, slot.fullRefund ? 1 : 0
                });

                if (refundBatch.size() >= BATCH_SIZE) {
                    writer.writeBatch(refundSql, refundBatch, DatasetPersistenceService.REFUNDS_SQL_TYPES);
                    refundBatch.clear();
                }
            }
        }

        if (!refundBatch.isEmpty()) {
            writer.writeBatch(refundSql, refundBatch, DatasetPersistenceService.REFUNDS_SQL_TYPES);
            refundBatch.clear();
        }
    }

    private List<Object[]> buildStoreNightCostRows(
        List<String> nightStores,
        Map<String, String> storeCityMap,
        BigDecimal nightStoreCost,
        LocalDate maxPostLaunchDate,
        Map<String, Integer> counts
    ) {
        LocalDate launchDate = DataCleaningRules.LAUNCH_IST.toLocalDate();
        List<Object[]> batch = new ArrayList<>();
        for (String storeId : nightStores) {
            String city = storeCityMap.get(storeId);
            for (LocalDate d = launchDate; !d.isAfter(maxPostLaunchDate); d = d.plusDays(1)) {
                int cnt = counts.getOrDefault(storeId + "|" + d, 0);
                batch.add(new Object[]{storeId, Date.valueOf(d), city, nightStoreCost, cnt});
            }
        }
        return batch;
    }

    private List<AuditLogRow> buildAuditLogs(
        String runId, CleaningSummary res, int storeNightRows, int nightsCovered, int nightStoreCount
    ) throws IOException {
        List<AuditLogRow> logs = new ArrayList<>();
        logs.add(makeLog(runId, "INGESTION", "RAW_ORDERS_LOADED",
            "Total raw rows read from orders.csv before cleaning.",
            res.rawRowCount, Map.of("delivered_clean", res.cleanedDeliveredCount, "cancelled", res.cancelledOrdersCount, "refunds", res.refundRowsLoaded)));

        logs.add(makeLog(runId, "TIMEZONE", "UTC_TIMESTAMPS_NORMALIZED",
            "Converted legacy_pos ISO-8601 UTC timestamps to IST (+05:30) before night/day classification.",
            res.utcRawRowCount, Map.of("post_launch_night_day_reclassified_if_skipped", res.utcMisclassifiedNightDay)));

        logs.add(makeLog(runId, "DEDUPLICATION", "DUPLICATE_ORDER_IDS_REMOVED",
            "Deduplicated by order_id after normalizing city spellings and UTC->IST timestamps.",
            res.duplicateRowsRemoved, Map.of(
                "exact_full_row_duplicates", res.exactDuplicates,
                "city_spelling_diff_duplicates", res.cityDiffDuplicates,
                "utc_vs_ist_source_diff_duplicates", res.sourceDiffDuplicates,
                "both_city_and_source_diff_duplicates", res.bothDiffDuplicates,
                "duplicate_test_rows", res.duplicateTestRows
            )));

        logs.add(makeLog(runId, "CITY_NORMALIZATION", "CITY_SPELLING_CORRECTIONS",
            "Mapped non-canonical city spellings and trailing whitespace to Bengaluru, Mumbai, Gurugram, Hyderabad.",
            res.cityCorrectionsCount, res.cityVariantCounts));

        logs.add(makeLog(runId, "FILTERING", "TEST_ORDERS_REMOVED",
            "Excluded QA test orders flagged is_test=true (customer_id=C_TEST_QA).",
            res.testRowsDeduped, Map.of("raw_test_rows", res.rawTestRows, "deduped_test_rows", res.testRowsDeduped)));

        logs.add(makeLog(runId, "REFUNDS", "NEGATIVE_REFUND_ROWS_EXTRACTED",
            "Moved negative REFUNDED (-R) rows to refunds table linked to parent order_id.",
            res.refundRowsLoaded, Map.of(
                "refunds_crossing_night_day_boundary", res.refundDiffNightFlag,
                "refunds_crossing_launch_boundary", res.refundDiffLaunchFlag,
                "orphan_refunds", res.orphanRefunds
            )));

        logs.add(makeLog(runId, "COST_GRID", "STORE_NIGHT_GRID_POPULATED",
            "Seeded full store-night calendar across all night-enabled stores since launch (including zero-order store-nights if any).",
            storeNightRows, Map.of("nights_covered", nightsCovered, "night_enabled_stores", nightStoreCount)));

        if (res.invalidRecordsCount > 0) {
            logs.add(makeLog(runId, "VALIDATION", "MALFORMED_OR_INVALID_ROWS_SKIPPED",
                "Skipped malformed or referentially invalid rows during staged ingestion.",
                res.invalidRecordsCount, Map.of("samples", res.invalidSamples)));
        }
        return logs;
    }

    private AuditLogRow makeLog(String runId, String stage, String issueType, String desc, int affected, Object details) throws IOException {
        return new AuditLogRow(runId, stage, issueType, desc, affected, objectMapper.writeValueAsString(details));
    }

    private static String requireNonBlank(String val, String field) {
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("Missing required value for '" + field + "'");
        }
        return val.trim();
    }

    private static boolean parseStrictBoolean(String val, String field) {
        if (val == null) throw new IllegalArgumentException("Missing boolean '" + field + "'");
        String s = val.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(s) || "1".equals(s)) return true;
        if ("false".equals(s) || "0".equals(s)) return false;
        throw new IllegalArgumentException("Invalid boolean '" + val + "' for '" + field + "'");
    }
}
