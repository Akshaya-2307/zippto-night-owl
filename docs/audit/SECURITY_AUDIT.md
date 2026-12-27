# Security & Production Readiness Audit

**Scope:** Spring Security (`SecurityConfig.java`), Dataset Ingestion (`DataIngestionController.java`), Report Exports (`ReportExportService.java`), Database Pool & Credentials (`application*.properties`), Exception Handling (`GlobalExceptionHandler.java`), and Frontend Client (`api.js`, `DataQualityPage.jsx`).

---

## 1. Security Controls Matrix

| Control Area | Verification Result | Implementation Details & Evidence |
|---|---|---|
| **Admin Authentication on Ingestion** | **VERIFIED** | `POST /api/data/import`, `/api/data/upload`, `/api/data/optimize-storage`, `/api/data/verify-admin-key` validate `X-Admin-Key` using constant-time `MessageDigest.isEqual(...)` in [DataIngestionController.java](../../backend/src/main/java/com/zippto/analytics/controller/DataIngestionController.java) when `ZIPPTO_ADMIN_API_KEY` is configured (`application-prod.properties` requires `${ZIPPTO_ADMIN_API_KEY}` with no insecure default). |
| **Destructive Confirmation Gate** | **VERIFIED** | Confirmed live (`400 BAD_REQUEST` returned when calling `POST /api/data/import` without `confirm=true` or `X-Zippto-Confirm: true`). |
| **ZIP Bomb & Path Traversal Defense** | **VERIFIED** | `DataIngestionController.extractSafely()` enforces `MAX_ZIP_ENTRIES = 100`, `MAX_SINGLE_FILE_BYTES = 150 MB`, `MAX_UNCOMPRESSED_BYTES = 250 MB`, rejects `..` / path escape outside temp staging dir, and restricts extensions to `.csv`, `.json`, `.md`, `.txt`. |
| **SQL Injection Prevention** | **VERIFIED** | All analytical filters in [SqlFilterBuilder.java](../../backend/src/main/java/com/zippto/analytics/analytics/SqlFilterBuilder.java) use parameterized `?` JDBC placeholders and validated `AnalyticsFilter` enums (`NIGHT`/`DAY`, `ALL`/`POST_LAUNCH`/`PRE_LAUNCH`, `free_delivery`/`control`). |
| **CSV Formula Injection (`CWE-1236`)** | **FIXED & VERIFIED** | Hardened `ReportExportService.cell()` to neutralize leading `=`, `+`, `-`, `@`, `\t`, `\r` on non-numeric strings (`'=CMD...`) while keeping valid negative numbers (`-631513.43`, `-21.52`) intact; covered by JUnit (`ExperimentStatisticsTest`). |
| **Security Response Headers** | **FIXED & VERIFIED** | Verified live headers on `/api/health`: `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy: strict-origin-when-cross-origin`. |
| **CORS Origin Restriction** | **VERIFIED** | Stateless API (`SessionCreationPolicy.STATELESS`), allowed origins driven by `zippto.cors.allowed-origins` (`${CORS_ORIGINS:...}`), credentials disabled (`allowCredentials=false`), restricted methods `GET, POST, OPTIONS`. |
| **Error Sanitization** | **VERIFIED** | [GlobalExceptionHandler.java](../../backend/src/main/java/com/zippto/analytics/exception/GlobalExceptionHandler.java) intercepts `DataAccessException`, `OutOfMemoryError`, `MaxUploadSizeExceededException`, returning generic messages without leaking SQL statements or DB secrets. |
| **Frontend Credential Hygiene** | **VERIFIED** | No DB credentials or server secrets exist anywhere in `zippto-analytics/frontend`; admin key entered interactively is held only in tab-scoped `sessionStorage` with a one-click Lock/Clear control. |
| **Connection Leak Guard** | **ADDED & VERIFIED** | Added `spring.datasource.hikari.leak-detection-threshold=30000` in both `application.properties` and `application-prod.properties`. |
