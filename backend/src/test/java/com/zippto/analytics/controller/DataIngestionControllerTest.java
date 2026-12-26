package com.zippto.analytics.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zippto.analytics.exception.DatabaseStorageFullException;
import com.zippto.analytics.exception.GlobalExceptionHandler;
import com.zippto.analytics.service.DatasetImportService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DataIngestionControllerTest {

    private static class StubImportService extends DatasetImportService {
        final AtomicInteger dirImports = new AtomicInteger();
        final AtomicInteger pathImports = new AtomicInteger();

        StubImportService() {
            super(null, null, new ObjectMapper());
        }

        @Override
        public Map<String, Object> importFromConfiguredDirectory() {
            dirImports.incrementAndGet();
            return Map.of("status", "COMPLETED", "cleanedDeliveredCount", 316981);
        }

        @Override
        public Map<String, Object> importFromDirectory(Path dir) {
            pathImports.incrementAndGet();
            return Map.of("status", "COMPLETED", "cleanedDeliveredCount", 316981);
        }
    }

    private MockMvc buildMvc(DatasetImportService importService, String configuredKey) {
        DataIngestionController controller = new DataIngestionController(importService);
        ReflectionTestUtils.setField(controller, "adminApiKey", configuredKey);
        return MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    private byte[] createDummyZip() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("orders.csv"));
            zos.write("order_id\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    @Test
    void authStatusNeverExposesKey() throws Exception {
        StubImportService svc = new StubImportService();
        MockMvc mvc = buildMvc(svc, "super-secret-admin-key");

        mvc.perform(get("/api/data/auth-status"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.adminKeyRequired").value(true))
            .andExpect(content().string(not(containsString("super-secret-admin-key"))));

        MockMvc openMvc = buildMvc(svc, "");
        openMvc.perform(get("/api/data/auth-status"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.adminKeyRequired").value(false));
    }

    @Test
    void verifyAdminKeyEnforcesExactMatch() throws Exception {
        StubImportService svc = new StubImportService();
        MockMvc mvc = buildMvc(svc, "secret-123");

        mvc.perform(post("/api/data/verify-admin-key"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error").value("FORBIDDEN"));

        mvc.perform(post("/api/data/verify-admin-key").header("X-Admin-Key", "wrong-key"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.message").value("Valid X-Admin-Key header is required for dataset ingestion."));

        mvc.perform(post("/api/data/verify-admin-key").header("X-Admin-Key", "secret-123"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.authorized").value(true));
    }

    @Test
    void importRequiresValidAdminKeyWhenConfigured() throws Exception {
        StubImportService svc = new StubImportService();
        MockMvc mvc = buildMvc(svc, "secret-123");

        mvc.perform(post("/api/data/import?confirm=true").header("X-Zippto-Confirm", "true"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.message").value("Valid X-Admin-Key header is required for dataset ingestion."));
        assertEquals(0, svc.dirImports.get());

        mvc.perform(post("/api/data/import?confirm=true")
                .header("X-Zippto-Confirm", "true")
                .header("X-Admin-Key", "secret-123"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertEquals(1, svc.dirImports.get());
    }

    @Test
    void uploadZipRequiresValidAdminKeyWhenConfigured() throws Exception {
        StubImportService svc = new StubImportService();
        MockMvc mvc = buildMvc(svc, "secret-123");

        MockMultipartFile file = new MockMultipartFile(
            "file", "dataset.zip", "application/zip", createDummyZip()
        );

        mvc.perform(multipart("/api/data/upload")
                .file(file)
                .param("confirm", "true")
                .header("X-Zippto-Confirm", "true"))
            .andExpect(status().isForbidden());
        assertEquals(0, svc.pathImports.get());

        mvc.perform(multipart("/api/data/upload")
                .file(file)
                .param("confirm", "true")
                .header("X-Zippto-Confirm", "true")
                .header("X-Admin-Key", "secret-123"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertEquals(1, svc.pathImports.get());
    }

    @Test
    void uploadZipReturns507WhenDatabaseStorageFull() throws Exception {
        DatasetImportService failingSvc = new DatasetImportService(null, null, new ObjectMapper()) {
            @Override
            public Map<String, Object> importFromDirectory(Path dir) {
                throw new DatabaseStorageFullException(
                    "MySQL storage limit reached (Error 1114: table 'orders' is full) at 83% progress.",
                    new RuntimeException("simulated 1114")
                );
            }
        };
        MockMvc mvc = buildMvc(failingSvc, "secret-123");
        MockMultipartFile file = new MockMultipartFile(
            "file", "dataset.zip", "application/zip", createDummyZip()
        );

        mvc.perform(multipart("/api/data/upload")
                .file(file)
                .param("confirm", "true")
                .header("X-Zippto-Confirm", "true")
                .header("X-Admin-Key", "secret-123"))
            .andExpect(status().isInsufficientStorage())
            .andExpect(jsonPath("$.error").value("STORAGE_FULL"))
            .andExpect(jsonPath("$.message").value(containsString("Error 1114")));
    }
}
