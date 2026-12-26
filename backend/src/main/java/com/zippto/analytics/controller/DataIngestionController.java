package com.zippto.analytics.controller;

import com.zippto.analytics.service.DatasetImportService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@RestController
@RequestMapping("/api/data")
public class DataIngestionController {

    private static final int MAX_ZIP_ENTRIES = 100;
    private static final long MAX_SINGLE_FILE_BYTES = 150L * 1024 * 1024; // 150 MB per ZIP entry guard
    private static final long MAX_UNCOMPRESSED_BYTES = 250L * 1024 * 1024; // 250 MB total uncompressed zip-bomb guard
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".csv", ".json", ".md", ".txt");

    private final DatasetImportService importService;

    @Value("${zippto.admin.api-key:}")
    private String adminApiKey;

    public DataIngestionController(DatasetImportService importService) {
        this.importService = importService;
    }

    @GetMapping("/auth-status")
    public ResponseEntity<Map<String, Object>> getAuthStatus() {
        return ResponseEntity.ok(Map.of("adminKeyRequired", isAdminKeyConfigured()));
    }

    @PostMapping("/verify-admin-key")
    public ResponseEntity<Map<String, Object>> verifyAdminKey(
        @RequestHeader(value = "X-Admin-Key", required = false) String providedKey
    ) {
        validateAdminKey(providedKey);
        return ResponseEntity.ok(Map.of(
            "authorized", true,
            "adminKeyRequired", isAdminKeyConfigured()
        ));
    }

    @PostMapping("/import")
    public ResponseEntity<Map<String, Object>> triggerImport(
        @RequestParam(defaultValue = "false") boolean confirm,
        @RequestHeader(value = "X-Zippto-Confirm", required = false) String confirmHeader,
        @RequestHeader(value = "X-Admin-Key", required = false) String providedKey
    ) {
        authorizeDestructiveAction(confirm, confirmHeader, providedKey);
        return ResponseEntity.ok(importService.importFromConfiguredDirectory());
    }

    @PostMapping("/upload")
    public ResponseEntity<Map<String, Object>> uploadZip(
        @RequestParam("file") MultipartFile file,
        @RequestParam(defaultValue = "false") boolean confirm,
        @RequestHeader(value = "X-Zippto-Confirm", required = false) String confirmHeader,
        @RequestHeader(value = "X-Admin-Key", required = false) String providedKey
    ) throws IOException {
        authorizeDestructiveAction(confirm, confirmHeader, providedKey);

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded file is empty.");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (!name.endsWith(".zip")) {
            throw new IllegalArgumentException("Please upload a valid dataset ZIP archive (.zip).");
        }

        Path datasetDir = importService.ensureDatasetDirectory();
        Path stagingDir = Files.createTempDirectory(datasetDir, ".zippto-staging-");
        try {
            int extracted = extractSafely(file.getInputStream(), stagingDir);
            if (extracted == 0) {
                throw new IllegalArgumentException("Uploaded ZIP archive contained no supported dataset files (.csv, .json).");
            }
            syncStagingToDatasetDir(stagingDir, datasetDir);
        } finally {
            deleteDirectoryQuietly(stagingDir);
        }
        Map<String, Object> result = importService.importFromDirectory(datasetDir);
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @GetMapping("/storage-check")
    public ResponseEntity<Map<String, Object>> checkStorageBudget() {
        return ResponseEntity.ok(importService.inspectStorageAndBudget());
    }

    @PostMapping("/optimize-storage")
    public ResponseEntity<com.zippto.analytics.service.DatasetPersistenceService.CompressionMigrationReport> optimizeStorage(
        @RequestParam(defaultValue = "false") boolean confirm,
        @RequestParam(defaultValue = "false") boolean backupConfirmed,
        @RequestHeader(value = "X-Zippto-Confirm", required = false) String confirmHeader,
        @RequestHeader(value = "X-Admin-Key", required = false) String providedKey
    ) {
        authorizeDestructiveAction(confirm, confirmHeader, providedKey);
        return ResponseEntity.ok(importService.optimizeStorageWithBackupConfirmation(backupConfirmed));
    }

    @GetMapping("/import-status")
    public ResponseEntity<Map<String, Object>> getImportStatus() {
        return ResponseEntity.ok(importService.getLatestStatus());
    }

    @GetMapping("/import-history")
    public ResponseEntity<List<Map<String, Object>>> getImportHistory() {
        return ResponseEntity.ok(importService.getImportHistory());
    }

    private boolean isAdminKeyConfigured() {
        return adminApiKey != null && !adminApiKey.isBlank();
    }

    private void validateAdminKey(String providedKey) {
        if (isAdminKeyConfigured()) {
            byte[] expected = adminApiKey.getBytes(StandardCharsets.UTF_8);
            byte[] actual = (providedKey == null ? "" : providedKey).getBytes(StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(expected, actual)) {
                throw new SecurityException("Valid X-Admin-Key header is required for dataset ingestion.");
            }
        }
    }

    private void authorizeDestructiveAction(boolean confirm, String confirmHeader, String providedKey) {
        validateAdminKey(providedKey);
        boolean confirmed = confirm || "true".equalsIgnoreCase(confirmHeader) || "REIMPORT".equalsIgnoreCase(confirmHeader);
        if (!confirmed) {
            throw new IllegalArgumentException("Destructive dataset re-import requires confirmation (?confirm=true or header X-Zippto-Confirm: true).");
        }
    }

    private int extractSafely(InputStream is, Path tempDir) throws IOException {
        int entryCount = 0;
        int extractedFiles = 0;
        long totalBytes = 0;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(is)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                if (++entryCount > MAX_ZIP_ENTRIES) {
                    throw new IllegalArgumentException("ZIP archive exceeds maximum allowed entry count (" + MAX_ZIP_ENTRIES + ").");
                }
                String entryName = entry.getName();
                if (entryName.contains("..")) {
                    throw new IllegalArgumentException("Unsafe ZIP entry path rejected: " + entryName);
                }
                String baseName = Path.of(entryName).getFileName().toString();
                if (baseName.startsWith("._") || baseName.isBlank()) {
                    zis.closeEntry();
                    continue;
                }
                String lower = baseName.toLowerCase();
                if (ALLOWED_EXTENSIONS.stream().noneMatch(lower::endsWith)) {
                    throw new IllegalArgumentException("Unsupported file type inside ZIP: " + baseName);
                }

                Path target = tempDir.resolve(baseName).normalize();
                if (!target.startsWith(tempDir)) {
                    throw new IllegalArgumentException("Unsafe ZIP target path rejected.");
                }

                try (var out = Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                    long entryBytes = 0;
                    int len;
                    while ((len = zis.read(buffer)) > 0) {
                        entryBytes += len;
                        if (entryBytes > MAX_SINGLE_FILE_BYTES) {
                            throw new IllegalArgumentException(
                                "ZIP entry '" + baseName + "' exceeds the 150 MB single-file safety limit."
                            );
                        }
                        totalBytes += len;
                        if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                            throw new IllegalArgumentException("ZIP archive exceeds 250 MB uncompressed safety limit.");
                        }
                        out.write(buffer, 0, len);
                    }
                }
                extractedFiles++;
                zis.closeEntry();
            }
        }
        return extractedFiles;
    }

    private void syncStagingToDatasetDir(Path stagingDir, Path datasetDir) throws IOException {
        try (var existing = Files.list(datasetDir)) {
            existing.filter(Files::isRegularFile)
                .filter(p -> {
                    String lower = p.getFileName().toString().toLowerCase();
                    return ALLOWED_EXTENSIONS.stream().anyMatch(lower::endsWith);
                })
                .forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                });
        }
        try (var staged = Files.list(stagingDir)) {
            staged.filter(Files::isRegularFile).forEach(src -> {
                Path dest = datasetDir.resolve(src.getFileName().toString());
                try {
                    Files.move(src, dest, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ex) {
                    throw new IllegalStateException("Failed to move extracted file '" + src.getFileName() + "' into " + datasetDir, ex);
                }
            });
        }
    }

    private void deleteDirectoryQuietly(Path dir) {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}
