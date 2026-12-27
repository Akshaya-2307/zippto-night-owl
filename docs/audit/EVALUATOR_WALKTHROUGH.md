# External Evaluator Reproduction & Verification Walkthrough

Use this guide to independently verify tests, build health, MySQL `8.0` schema integrity, live REST responses, and CSV/SQL parity.

---

## 1. Verify Automated Unit & Integration Tests (`30 / 30` Passing)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
cd "c:\Users\sabar\Desktop\Zippto Night Owl\zippto-analytics\backend"
mvn -B -o clean test
```

Key verified test suites in `zippto-analytics/backend/src/test/java/com/zippto/analytics/`:
- `cleaning/DataCleaningRulesTest.java` — UTC→IST offset, canonical city spelling, night window, refund suffix rules.
- `controller/DataIngestionControllerTest.java` — `X-Admin-Key` auth, `confirm=true` guard, ZIP bomb / path-traversal checks, `SQL Error 1114` HTTP `507` mapping.
- `dto/AnalyticsFilterTest.java` — Filter parsing and validation boundaries.
- `service/DatasetStorageAndRetryTest.java` — Missing directory initialization, staging extraction, atomic retries.
- `service/ExperimentStatisticsTest.java` — Welch t-test, two-proportion z-test, Night AOV null-effect parity, and CSV CWE-1236 formula neutralization.
- `service/AiAnalyticsServiceTest.java` — Deterministic routing and grounding checks for all 8 Phase-9 evaluation prompts.

---

## 2. Verify Frontend Production Bundle

```powershell
cd "c:\Users\sabar\Desktop\Zippto Night Owl\zippto-analytics\frontend"
npm install
npm run build
```

---

## 3. Start Backend & Probe Against Local MySQL 8

Ensure MySQL `8.0` has schema `zippto_night_owl` initialized (`DB_URL`, `DB_USERNAME=root`, `DB_PASSWORD=root`):

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
cd "c:\Users\sabar\Desktop\Zippto Night Owl\zippto-analytics\backend"
mvn spring-boot:run
```

Quick API verification checks once listening on `http://localhost:8085`:
- Health & loaded dataset count: `GET /api/health` → expect `"status": "UP"`, `"deliveredOrdersLoaded": 316981`
- Executive P&L & Night CM: `GET /api/analytics/contribution-margin?period=POST_LAUNCH` → Night `−631513.43`, Day `14030313.76`
- ITT Experiment & AOV Welch/Clustered SE: `GET /api/experiment/summary` → `nightOrdersPerUser` lift `+14.85%`, `nightAovComparison.pValueDisplay = "0.7072"`
- All 12 Questions & CSV Export: `GET /api/dashboard/business-questions` & `GET /api/reports/export/csv?type=questions`
- AI Grounded Q&A: `POST /api/ai/ask` with `{"question":"What is the break-even order volume?"}` → `intent: "BREAK_EVEN_ANALYSIS"`, `42,308` orders.

---

## 4. Analytical Reference Files

- Official SQL queries: [database/analytical_queries.sql](../../database/analytical_queries.sql)
- Schema & TiDB DDL: [database/schema.sql](../../database/schema.sql), [database/indexes.sql](../../database/indexes.sql), [database/tidb_schema_and_indexes.sql](../../database/tidb_schema_and_indexes.sql)
- Executive Submission Report: [reports/business_analysis.md](../../reports/business_analysis.md)
- Data Quality Waterfall: [reports/data_quality_report.md](../../reports/data_quality_report.md)
