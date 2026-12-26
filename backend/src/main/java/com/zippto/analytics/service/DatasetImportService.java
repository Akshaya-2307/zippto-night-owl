package com.zippto.analytics.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zippto.analytics.cleaning.DataCleaningRules;
import com.zippto.analytics.entity.ImportRunEntity;
import com.zippto.analytics.repository.ImportRunRepository;
import com.zippto.analytics.service.DatasetPersistenceService.AuditLogRow;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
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
 * Staged CSV/JSON dataset validation & ingestion service for ~340k raw order rows.
 * Validates all required files, headers, data types, and foreign keys in memory
 * BEFORE atomically replacing production MySQL analytics tables.
 */
@Service
public class DatasetImportService {

    private static final Logger log = LoggerFactory.getLogger(DatasetImportService.class);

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

    private final DatasetPersistenceService persistenceService;
    private final ImportRunRepository importRunRepo;
    private final ObjectMapper objectMapper;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger progressPct = new AtomicInteger(0);
    private final AtomicReference<String> currentStage = new AtomicReference<>("IDLE");

    @Value("${zippto.dataset.dir:../../data/extracted}")
    private String datasetDir;

    public DatasetImportService(
        DatasetPersistenceService persistenceService,
        ImportRunRepository importRunRepo,
        ObjectMapper objectMapper
    ) {
        this.persistenceService = persistenceService;
        this.importRunRepo = importRunRepo;
        this.objectMapper = objectMapper;
    }

    public boolean isRunning() {
        return running.get();
    }

    public Map<String, Object> getLatestStatus() {
        Map<String, Object> resp = new LinkedHashMap<>();
        boolean inProgress = running.get();
        resp.put("inProgress", inProgress);
        resp.put("progressPct", inProgress ? progressPct.get() : 100);
        resp.put("currentStage", inProgress ? currentStage.get() : "IDLE");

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

    public Map<String, Object> importFromConfiguredDirectory() {
        return importFromDirectory(Path.of(datasetDir).toAbsolutePath().normalize());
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

            // 2. Stage & validate dimensions in memory
            progressPct.set(20);
            currentStage.set("STAGING_DIMENSIONS");

            List<Object[]> riderCostRows = stageRiderCosts(dir.resolve("cost_rider_by_hour.csv"));
            StagedStores stagedStores = stageStores(dir.resolve("stores.csv"));
            StagedSet stagedRiders = stageRiders(dir.resolve("riders.csv"));
            StagedSet stagedCustomers = stageCustomers(dir.resolve("customers.csv"));
            List<Object[]> experimentRows = stageExperimentAssignments(dir.resolve("experiment_assignment.csv"), stagedCustomers.ids());

            // 3. Stage, validate, normalize, deduplicate, and link orders & refunds in memory
            progressPct.set(35);
            currentStage.set("CLEANING_ORDERS");

            CleaningResult res = stageOrdersAndRefunds(
                dir.resolve("orders.csv"),
                stagedCustomers.ids(),
                stagedStores.storeCityMap().keySet(),
                stagedRiders.ids()
            );

            if (res.cleanedDeliveredCount == 0) {
                throw new IllegalArgumentException("Validation failed: 0 valid delivered orders found in orders.csv.");
            }
            if (res.rawRowCount > 0 && (double) res.invalidRecordsCount / res.rawRowCount > 0.15) {
                throw new IllegalArgumentException(String.format(
                    "Validation aborted: %d of %d rows (%.1f%%) were invalid. Existing database data was preserved.",
                    res.invalidRecordsCount, res.rawRowCount, (res.invalidRecordsCount * 100.0) / res.rawRowCount
                ));
            }

            // 4. Stage complete store-night cost grid (including 0-order store-nights)
            progressPct.set(60);
            currentStage.set("BUILDING_STORE_NIGHT_GRID");

            List<Object[]> storeNightRows = buildStoreNightCostRows(
                stagedStores.nightEnabledStores(),
                stagedStores.storeCityMap(),
                nightStoreCost,
                res.maxPostLaunchDate,
                res.storeNightOrderCounts
            );

            int nightsCovered = (int) (ChronoUnit.DAYS.between(DataCleaningRules.LAUNCH_IST.toLocalDate(), res.maxPostLaunchDate) + 1);
            List<AuditLogRow> auditLogs = buildAuditLogs(runId, res, storeNightRows.size(), nightsCovered, stagedStores.nightEnabledStores().size());

            // 5. Atomically swap production analytics tables inside one transaction
            progressPct.set(70);
            currentStage.set("PERSISTING_TRANSACTIONALLY");

            persistenceService.replaceAllAnalyticsData(
                grossMargin,
                packagingCost,
                nightStoreCost,
                notes,
                riderCostRows,
                stagedStores.rows(),
                stagedRiders.rows(),
                stagedCustomers.rows(),
                experimentRows,
                res.orderRows,
                res.refundRows,
                storeNightRows,
                auditLogs,
                stageMsg -> {
                    currentStage.set(stageMsg);
                    progressPct.set(Math.min(95, progressPct.get() + 5));
                }
            );

            progressPct.set(100);
            currentStage.set("COMPLETED");

            run.setStatus("COMPLETED");
            run.setCompletedAt(LocalDateTime.now());
            run.setRawRowCount(res.rawRowCount);
            run.setUtcRawRowCount(res.utcRawRowCount);
            run.setDuplicateRowsRemoved(res.duplicateRowsRemoved);
            run.setTestRowsRemoved(res.testRowsDeduped);
            run.setCancelledOrdersCount(res.cancelledOrdersCount);
            run.setRefundRowsLoaded(res.refundRowsLoaded);
            run.setCleanedDeliveredCount(res.cleanedDeliveredCount);
            run.setCityCorrectionsCount(res.cityCorrectionsCount);
            run.setInvalidRecordsCount(res.invalidRecordsCount);
            run.setMessage(String.format(
                "Imported %d cleaned delivered orders (%d night, %d day post-launch), %d refunds, %d cancelled, %d store-nights.",
                res.cleanedDeliveredCount, res.postLaunchNightCount, res.postLaunchDayCount,
                res.refundRowsLoaded, res.cancelledOrdersCount, storeNightRows.size()
            ));
            importRunRepo.save(run);
            log.info("Dataset import {} completed: {}", runId, run.getMessage());
            running.set(false);
            return getLatestStatus();

        } catch (IllegalArgumentException ex) {
            log.warn("Dataset import {} rejected during validation: {}", runId, ex.getMessage());
            markFailed(run, ex.getMessage());
            throw ex;
        } catch (Exception ex) {
            log.error("Dataset import {} failed", runId, ex);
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
        importRunRepo.save(run);
    }

    private void validateDirectoryAndFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("Dataset directory does not exist: " + dir);
        }
        List<String> missing = new ArrayList<>();
        for (String f : REQUIRED_FILES) {
            Path p = dir.resolve(f);
            if (!Files.isRegularFile(p) || !Files.isReadable(p)) {
                missing.add(f);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Missing required dataset files: " + String.join(", ", missing));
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

    private List<Object[]> stageRiderCosts(Path path) throws IOException {
        List<Object[]> rows = new ArrayList<>();
        Set<Integer> seenHours = new HashSet<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "cost_rider_by_hour.csv", List.of("hour", "rider_cost_per_order"));
            for (CSVRecord rec : parser) {
                try {
                    int hour = Integer.parseInt(rec.get("hour").trim());
                    if (hour < 0 || hour > 23) {
                        throw new IllegalArgumentException("Invalid hour " + hour);
                    }
                    BigDecimal cost = new BigDecimal(rec.get("rider_cost_per_order").trim());
                    if (seenHours.add(hour)) {
                        rows.add(new Object[]{hour, cost});
                    }
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in cost_rider_by_hour.csv: " + ex.getMessage());
                }
            }
        }
        if (rows.size() < 24) {
            throw new IllegalArgumentException("cost_rider_by_hour.csv must cover all 24 hours (0-23); found " + rows.size());
        }
        return rows;
    }

    private record StagedStores(List<Object[]> rows, List<String> nightEnabledStores, Map<String, String> storeCityMap) {}
    private record StagedSet(List<Object[]> rows, Set<String> ids) {}

    private StagedStores stageStores(Path path) throws IOException {
        List<Object[]> rows = new ArrayList<>();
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
                    if (storeCityMap.putIfAbsent(id, city) == null) {
                        rows.add(new Object[]{id, city, night ? 1 : 0});
                        if (night) nightStores.add(id);
                    }
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in stores.csv: " + ex.getMessage());
                }
            }
        }
        if (rows.isEmpty()) throw new IllegalArgumentException("stores.csv contains no records.");
        return new StagedStores(rows, nightStores, storeCityMap);
    }

    private StagedSet stageRiders(Path path) throws IOException {
        List<Object[]> rows = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "riders.csv", List.of("rider_id", "city"));
            for (CSVRecord rec : parser) {
                try {
                    String id = requireNonBlank(rec.get("rider_id"), "rider_id");
                    String city = DataCleaningRules.normalizeCity(rec.get("city"));
                    if (ids.add(id)) {
                        rows.add(new Object[]{id, city});
                    }
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in riders.csv: " + ex.getMessage());
                }
            }
        }
        if (rows.isEmpty()) throw new IllegalArgumentException("riders.csv contains no records.");
        return new StagedSet(rows, ids);
    }

    private StagedSet stageCustomers(Path path) throws IOException {
        List<Object[]> rows = new ArrayList<>(45000);
        Set<String> ids = new HashSet<>(50000);
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8);
             CSVParser parser = csvFormat().parse(br)) {
            validateHeaders(parser, "customers.csv", List.of("customer_id", "city", "signup_date"));
            for (CSVRecord rec : parser) {
                try {
                    String id = requireNonBlank(rec.get("customer_id"), "customer_id");
                    String city = DataCleaningRules.normalizeCity(rec.get("city"));
                    LocalDate signup = LocalDate.parse(rec.get("signup_date").trim());
                    if (ids.add(id)) {
                        rows.add(new Object[]{id, city, Date.valueOf(signup)});
                    }
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in customers.csv: " + ex.getMessage());
                }
            }
        }
        if (rows.isEmpty()) throw new IllegalArgumentException("customers.csv contains no records.");
        return new StagedSet(rows, ids);
    }

    private List<Object[]> stageExperimentAssignments(Path path, Set<String> validCustomers) throws IOException {
        List<Object[]> rows = new ArrayList<>(45000);
        Set<String> seen = new HashSet<>(50000);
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
                    LocalDate assignedAt = LocalDate.parse(rec.get("assigned_at").trim());
                    if (seen.add(cid)) {
                        rows.add(new Object[]{cid, grp, Date.valueOf(assignedAt)});
                    }
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Invalid row #" + rec.getRecordNumber() + " in experiment_assignment.csv: " + ex.getMessage());
                }
            }
        }
        if (rows.isEmpty()) throw new IllegalArgumentException("experiment_assignment.csv contains no records.");
        return rows;
    }

    private static final class ParsedOrder {
        String orderId;
        String customerId;
        String storeId;
        String riderId;
        String city;
        String rawCity;
        LocalDateTime createdAtIst;
        String originalCreatedAt;
        String sourceSystem;
        boolean wasUtc;
        String status;
        BigDecimal gmv;
        BigDecimal discount;
        BigDecimal deliveryFee;
        String promoCode;
        int promisedMinutes;
        BigDecimal deliveredMinutes;
        boolean isTest;
        LocalDate operatingDate;
        int orderHour;
        String hourBand;
        int weekNumber;
        boolean isNight;
        boolean isPostLaunch;
        Boolean isOnTime;
    }

    private static final class CleaningResult {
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
        List<Object[]> orderRows = new ArrayList<>(330000);
        List<Object[]> refundRows = new ArrayList<>(12000);
        Map<String, Integer> storeNightOrderCounts = new HashMap<>();

        void addInvalidSample(long recordNumber, String reason) {
            invalidRecordsCount++;
            if (invalidSamples.size() < 20) {
                invalidSamples.add("row " + recordNumber + ": " + reason);
            }
        }
    }

    private CleaningResult stageOrdersAndRefunds(
        Path ordersPath,
        Set<String> validCustomers,
        Set<String> validStores,
        Set<String> validRiders
    ) throws IOException {
        CleaningResult res = new CleaningResult();
        Map<String, ParsedOrder> dedupOrders = new LinkedHashMap<>(350000);
        Map<String, ParsedOrder> dedupRefunds = new LinkedHashMap<>(12000);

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
                    String sourceSystem = requireNonBlank(rec.get("source_system"), "source_system");
                    boolean wasUtc = DataCleaningRules.isUtcTimestamp(rawCreatedAt, sourceSystem);
                    if (wasUtc) res.utcRawRowCount++;

                    String rawCity = rec.get("city");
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
                    BigDecimal discount = new BigDecimal(rec.get("discount").trim());
                    BigDecimal deliveryFee = new BigDecimal(rec.get("delivery_fee").trim());
                    if (!"REFUNDED".equals(status) && gmv.compareTo(BigDecimal.ZERO) < 0) {
                        throw new IllegalArgumentException("Negative GMV on non-refund order " + orderId);
                    }

                    String promoRaw = rec.get("promo_code").trim();
                    String promo = promoRaw.isEmpty() ? null : promoRaw.toUpperCase(Locale.ROOT);
                    if (promo != null && !VALID_PROMOS.contains(promo)) {
                        throw new IllegalArgumentException("Unknown promo_code '" + promo + "'");
                    }

                    int promisedMinutes = Integer.parseInt(rec.get("promised_minutes").trim());
                    String delivMinStr = rec.get("delivered_minutes").trim();
                    BigDecimal deliveredMinutes = delivMinStr.isEmpty() ? null : new BigDecimal(delivMinStr);

                    ParsedOrder po = new ParsedOrder();
                    po.orderId = orderId;
                    po.customerId = requireNonBlank(rec.get("customer_id"), "customer_id");
                    po.storeId = requireNonBlank(rec.get("store_id"), "store_id");
                    po.riderId = requireNonBlank(rec.get("rider_id"), "rider_id");
                    po.city = canonicalCity;
                    po.rawCity = rawCity;
                    po.createdAtIst = ist;
                    po.originalCreatedAt = rawCreatedAt;
                    po.sourceSystem = sourceSystem;
                    po.wasUtc = wasUtc;
                    po.status = status;
                    po.gmv = gmv;
                    po.discount = discount;
                    po.deliveryFee = deliveryFee;
                    po.promoCode = promo;
                    po.promisedMinutes = promisedMinutes;
                    po.deliveredMinutes = deliveredMinutes;
                    po.isTest = isTest;
                    po.operatingDate = ist.toLocalDate();
                    po.orderHour = ist.getHour();
                    po.hourBand = DataCleaningRules.computeHourBand(po.orderHour);
                    po.weekNumber = DataCleaningRules.computeWeekNumber(po.operatingDate);
                    po.isNight = DataCleaningRules.isNightOrder(ist);
                    po.isPostLaunch = DataCleaningRules.isPostLaunch(ist);
                    if ("DELIVERED".equals(status) && po.deliveredMinutes != null) {
                        po.isOnTime = po.deliveredMinutes.compareTo(BigDecimal.valueOf(po.promisedMinutes)) <= 0;
                    }

                    Map<String, ParsedOrder> bucket = "REFUNDED".equals(status) ? dedupRefunds : dedupOrders;
                    ParsedOrder existing = bucket.get(orderId);
                    if (existing != null) {
                        res.duplicateRowsRemoved++;
                        if (isTest) res.duplicateTestRows++;
                        boolean sameCity = existing.rawCity.equals(po.rawCity);
                        boolean sameSrc = existing.sourceSystem.equals(po.sourceSystem);
                        if (sameCity && sameSrc) res.exactDuplicates++;
                        else if (!sameCity && sameSrc) res.cityDiffDuplicates++;
                        else if (sameCity) res.sourceDiffDuplicates++;
                        else res.bothDiffDuplicates++;

                        // Prefer canonical 'app'/IST representation over 'legacy_pos'/UTC
                        if (existing.wasUtc && !po.wasUtc) {
                            bucket.put(orderId, po);
                        }
                    } else {
                        bucket.put(orderId, po);
                    }
                } catch (Exception ex) {
                    res.addInvalidSample(rec.getRecordNumber(), ex.getMessage());
                }
            }
        }

        Map<String, ParsedOrder> deliveredMap = new HashMap<>(320000);
        LocalDate maxDate = null;

        for (ParsedOrder po : dedupOrders.values()) {
            if (po.isTest) {
                res.testRowsDeduped++;
                continue;
            }
            if (!validCustomers.contains(po.customerId) || !validStores.contains(po.storeId) || !validRiders.contains(po.riderId)) {
                res.addInvalidSample(0, "Foreign key mismatch on order " + po.orderId);
                continue;
            }
            if ("DELIVERED".equals(po.status)) {
                res.cleanedDeliveredCount++;
                deliveredMap.put(po.orderId, po);
                if (po.isPostLaunch) {
                    if (po.isNight) {
                        res.postLaunchNightCount++;
                        String key = po.storeId + "|" + po.operatingDate;
                        res.storeNightOrderCounts.merge(key, 1, Integer::sum);
                    } else {
                        res.postLaunchDayCount++;
                    }
                    if (maxDate == null || po.operatingDate.isAfter(maxDate)) {
                        maxDate = po.operatingDate;
                    }
                    if (po.wasUtc && po.originalCreatedAt.length() >= 13) {
                        try {
                            int rawHour = Integer.parseInt(po.originalCreatedAt.substring(11, 13));
                            boolean rawNight = rawHour >= 0 && rawHour < 4;
                            if (rawNight != po.isNight) res.utcMisclassifiedNightDay++;
                        } catch (NumberFormatException ignored) {}
                    }
                }
            } else if ("CANCELLED".equals(po.status)) {
                res.cancelledOrdersCount++;
            } else {
                res.addInvalidSample(0, "Unsupported status '" + po.status + "' on order " + po.orderId);
                continue;
            }

            res.orderRows.add(new Object[]{
                po.orderId, po.customerId, po.storeId, po.riderId, po.city, po.rawCity,
                Timestamp.valueOf(po.createdAtIst), po.originalCreatedAt, po.sourceSystem, po.wasUtc ? 1 : 0,
                po.status, po.gmv, po.discount, po.deliveryFee, po.promoCode,
                po.promisedMinutes, po.deliveredMinutes, Date.valueOf(po.operatingDate), po.orderHour,
                po.hourBand, po.weekNumber, po.isNight ? 1 : 0, po.isPostLaunch ? 1 : 0,
                po.isOnTime == null ? null : (po.isOnTime ? 1 : 0)
            });
        }
        if (maxDate != null) {
            res.maxPostLaunchDate = maxDate;
        }

        Set<String> seenRefundParents = new HashSet<>(12000);
        for (ParsedOrder rf : dedupRefunds.values()) {
            if (rf.isTest) {
                res.testRowsDeduped++;
                continue;
            }
            String parentId = DataCleaningRules.stripRefundSuffix(rf.orderId);
            ParsedOrder parent = deliveredMap.get(parentId);
            if (parent == null) {
                res.orphanRefunds++;
                res.addInvalidSample(0, "Orphan refund " + rf.orderId);
                continue;
            }
            if (!seenRefundParents.add(parentId)) {
                res.addInvalidSample(0, "Duplicate refund for parent order " + parentId);
                continue;
            }
            BigDecimal amount = rf.gmv.abs();
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                res.addInvalidSample(0, "Non-positive refund amount on " + rf.orderId);
                continue;
            }
            if (rf.isNight != parent.isNight) res.refundDiffNightFlag++;
            if (rf.isPostLaunch != parent.isPostLaunch) res.refundDiffLaunchFlag++;

            boolean isFull = amount.subtract(parent.gmv).abs().compareTo(new BigDecimal("0.02")) < 0;
            res.refundRows.add(new Object[]{
                rf.orderId, parentId, Timestamp.valueOf(rf.createdAtIst),
                rf.sourceSystem, rf.wasUtc ? 1 : 0, amount, isFull ? 1 : 0
            });
            res.refundRowsLoaded++;
        }

        return res;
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
        String runId, CleaningResult res, int storeNightRows, int nightsCovered, int nightStoreCount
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
