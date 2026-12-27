# Zippto Night Owl — Performance Optimization Report

**Objective:** Diagnose and eliminate slow initial loading, heavy route navigation, redundant SQL scans, and page-blocking skeletons without modifying any business calculations, experiment methodology, or UI design.  
**Environment Measured:** Spring Boot `3.3.5` (`Java 21`, `-Xms256m -Xmx768m`), Local MySQL `8.0` (`zippto_night_owl`, `316,981` cleaned delivered orders, `KEY_BLOCK_SIZE=4` compressed tables), Vite `5.4.21` / React `18.3.1`, Headless Chrome CDP (`CacheDisabled` on initial loads + gzip transfer encoding matching Vercel CDN).

---

## 1. Initial Performance Baseline (Measured Before Optimizations)

| Route | Baseline Ready (ms) | Baseline FCP (ms) | Baseline LCP (ms) | Baseline JS Payload | Slowest Baseline API Calls |
|---|---:|---:|---:|---:|---|
| `Landing (/)` | 3,979 | 440 | 440 | 1,033,288 B (1 chunk) | `/api/data-quality/summary=2821ms`, `/api/dashboard/overview=2784ms` |
| `Dashboard (/dashboard)` | 3,605 | 220 | 3,488 | 1,033,288 B | `/api/dashboard/overview=3205ms`, `/api/dashboard/city-performance=3000ms` |
| `Night vs Day (/night-vs-day)` | 2,438 | 128 | 2,364 | 1,033,288 B | `/api/orders/night-vs-day=2174ms`, `/api/delivery/on-time-performance=1828ms` |
| `Cities (/cities)` | 2,588 | 128 | 2,552 | 1,033,288 B | `/api/analytics/margin-by-city=2385ms`, `/api/analytics/margin-by-store=1731ms` |
| `Unit Economics (/unit-economics)` | 3,283 | 128 | 3,236 | 1,033,288 B | `/api/analytics/margin-by-city=3053ms`, `/api/analytics/margin-by-store=2490ms` |
| `Experiment (/experiment)` | 2,158 | 128 | 2,136 | 1,033,288 B | `/api/experiment/weekly-effect=1956ms`, `/api/experiment/summary=1472ms` |
| `Customers (/customers)` | **8,214** | 120 | **7,588** | 1,033,288 B | `/api/customers/repeat-rate=7429ms`, `/api/customers/behavior=2346ms` |
| `Data Quality (/data-quality)` | 4,009 | 148 | 3,988 | 1,033,288 B | `/api/data-quality/summary=3799ms`, `/api/dashboard/filters=509ms` |
| `Reports (/reports)` | **6,990** | 124 | **6,940** | 1,033,288 B | `/api/reports/summary=6785ms`, `/api/dashboard/filters=893ms` |

- **Initial Vite Build:** Single monolithic JS bundle `index-iwa4o111.js = 1,032.68 kB` (`300.87 kB` gzip).
- **Initial HTTP Wire Compression:** Disabled (`server.compression.enabled` defaulted to `false` in Spring Boot).

---

## 2. Bottlenecks Discovered & 3. Root Causes

1. **Monolithic Synchronous Frontend Bundle (`1,032.68 kB`):**
   - *Root Cause:* `App.jsx` statically imported all 10 routes (`Recharts`, `Framer Motion`, `Lucide`), forcing every route and `LandingPage` (which renders zero charts) to parse all dashboard code upfront.
2. **Render-Blocking Google Fonts Stylesheet (`index.html`):**
   - *Root Cause:* Synchronous `<link href="https://fonts.googleapis.com/..." rel="stylesheet" />` in `<head>` stalled FCP/load whenever external font DNS/TCP was slow or offline.
3. **Full-Page Blocking `Promise.all` Skeletons & Zero Client Caching:**
   - *Root Cause:* All analytical pages blocked rendering behind `if (loading) return <LoadingState />` until the slowest endpoint resolved (`margin-by-city`, `behavior`, or `repeat-rate`), wiped previously valid data on every filter click, and fired un-debounced API calls per search keystroke (`NightVsDayPage`) and per slider pixel (`UnitEconomicsPage`).
   - `LandingPage` called heavy `/api/data-quality/summary` (`2,821 ms`) solely to render `cleanedDeliveredCount`, rather than lightweight `/api/health`.
4. **Redundant Sequential MySQL Scans (`EXPLAIN ANALYZE` Verified):**
   - *Root Cause:*
     - `OrderAnalyticsService.getOverview()` scanned `173,726` post-launch rows (`2,816 ms` in `EXPLAIN ANALYZE`) separately from `ContributionMarginService.getContributionMarginSummary()` scanning the identical rows + `repeatRow`.
     - `DataQualityService.getSummary()` executed `7` sequential `SELECT COUNT(*) FROM orders` full/index scans + `raw_city <> city` (`497 ms` full table scan) + `source_system, was_utc` + storage snapshots (`3,799 ms`–`9,886 ms`).
     - `ContributionMarginService.getMarginByCity()` ran `rows`, `repeatRows`, and `getStoreNightCostByCity()` sequentially (`2,385 ms`–`3,053 ms`).
     - `OrderAnalyticsService.getFilterOptions()` ran a second `MIN/MAX(operating_date)` full `orders` scan despite `weeks` already containing start/end dates.
5. **Missing Server Read-Through Caching & HTTP Gzip Compression:**
   - *Root Cause:* Because analytics data mutates strictly on dataset imports (`POST /api/data/import` or `/upload`), re-executing identical `173k`-row MySQL aggregations on every tab navigation wasted `1.5–7.5s` per click; large JSON payloads like `/api/reports/summary` (`32.5 KB`) shipped uncompressed.

---

## 4. Files Modified

### Backend
- [AnalyticsCacheService.java](backend/src/main/java/com/zippto/analytics/service/AnalyticsCacheService.java) *(new)* — bounded (`512`-entry) thread-safe import-generation-versioned cache.
- [AnalyticsCacheWarmup.java](backend/src/main/java/com/zippto/analytics/service/AnalyticsCacheWarmup.java) *(new)* — non-blocking background `ApplicationReadyEvent` warmer for core `POST_LAUNCH`/`ALL` snapshots.
- [AnalyticsFilter.java](backend/src/main/java/com/zippto/analytics/dto/AnalyticsFilter.java) — canonical 9-field `cacheKey()` preventing cross-filter cache collisions.
- [DatasetImportService.java](backend/src/main/java/com/zippto/analytics/service/DatasetImportService.java) — atomic `analyticsCache.invalidateAll()` on import or storage migration completion.
- [OrderAnalyticsService.java](backend/src/main/java/com/zippto/analytics/service/OrderAnalyticsService.java) — consolidated `getOverview()` to reuse `ContributionMarginService` segments + parallel `repeatRow` (removing the duplicate `2.8s` scan), eliminated extra `min/max` scan in `getFilterOptions()`, wired versioned cache.
- [ContributionMarginService.java](backend/src/main/java/com/zippto/analytics/service/ContributionMarginService.java) — added `onTimeOrders` + `totalRefunds` into `segRows`, parallelized `getContributionMarginSummary()` and `getMarginByCity()`, wired versioned cache.
- [DataQualityService.java](backend/src/main/java/com/zippto/analytics/service/DataQualityService.java) — collapsed 7 `orders` `COUNT(*)` calls into 1 conditional scan + parallel dim/breakdown queries + live-import-aware cache bypass.
- [CustomerAnalyticsService.java](backend/src/main/java/com/zippto/analytics/service/CustomerAnalyticsService.java), [ExperimentAnalysisService.java](backend/src/main/java/com/zippto/analytics/service/ExperimentAnalysisService.java), [RevenueAnalyticsService.java](backend/src/main/java/com/zippto/analytics/service/RevenueAnalyticsService.java), [DeliveryPerformanceService.java](backend/src/main/java/com/zippto/analytics/service/DeliveryPerformanceService.java), [ForecastService.java](backend/src/main/java/com/zippto/analytics/service/ForecastService.java), [ReportExportService.java](backend/src/main/java/com/zippto/analytics/service/ReportExportService.java), [BusinessQuestionsService.java](backend/src/main/java/com/zippto/analytics/service/BusinessQuestionsService.java) — wired generation-versioned caching & parallel execution.
- [application.properties](backend/src/main/resources/application.properties) & [application-prod.properties](backend/src/main/resources/application-prod.properties) — enabled `server.compression.enabled=true` (`min-response-size=1024`) and `zippto.cache.warmup.enabled=true`.

### Frontend
- [index.html](frontend/index.html) — converted Google Fonts `<link>` to non-blocking async loading (`media="print" onload="this.media='all'"`).
- [vite.config.js](frontend/vite.config.js) — configured `manualChunks` (`react-vendor`, `charts-vendor`, `motion-vendor`, `icons-vendor`, `network-vendor`) + `preview.proxy`.
- [routes.js](frontend/src/routes.js) *(new)* & [App.jsx](frontend/src/App.jsx) — lazy route code-splitting (`React.lazy` + `Suspense`) with hover prefetching in [AppLayout.jsx](frontend/src/layouts/AppLayout.jsx) & [LandingPage.jsx](frontend/src/pages/LandingPage.jsx).
- [api.js](frontend/src/services/api.js) — added bounded (`64`-entry, 5-min TTL) read-through client cache + in-flight request deduplication (invalidated automatically on upload/import/compression).
- [LandingPage.jsx](frontend/src/pages/LandingPage.jsx) — switched order-count lookup from heavy `/api/data-quality/summary` (`2.8s`) to lightweight `/api/health`.
- [UiPrimitives.jsx](frontend/src/components/UiPrimitives.jsx), [ExecutiveDashboard.jsx](frontend/src/pages/ExecutiveDashboard.jsx), [NightVsDayPage.jsx](frontend/src/pages/NightVsDayPage.jsx), [CityPerformancePage.jsx](frontend/src/pages/CityPerformancePage.jsx), [UnitEconomicsPage.jsx](frontend/src/pages/UnitEconomicsPage.jsx), [ExperimentPage.jsx](frontend/src/pages/ExperimentPage.jsx), [CustomerAnalyticsPage.jsx](frontend/src/pages/CustomerAnalyticsPage.jsx), [DataQualityPage.jsx](frontend/src/pages/DataQualityPage.jsx) — staged Priority 1/2/3 section rendering, stale-while-revalidating preservation during filter updates, `250ms` search debounce, and `150ms` simulator slider debounce.

---

## 5. Optimizations Implemented (Summary)

1. **Vite Chunk & Route Splitting:** Reduced main application shell bundle by **95.7%** (`1,032.68 kB` → **`44.70 kB` / `13.02 kB` gzip**), isolated vendor bundles, and enabled instant hover-prefetching on nav links.
2. **Staged Priority Rendering & Stale Preservation:** Priority-1 KPIs and headers mount independently (`ExecutiveDashboard`, `UnitEconomicsPage`, `CityPerformancePage`, `NightVsDayPage`, `ExperimentPage`, `CustomerAnalyticsPage`); filter updates keep existing metrics visible (`Updating…` badge) rather than flashing full-screen skeletons.
3. **Import-Versioned Server Cache & Async Warmup:** Background `AnalyticsCacheWarmup` warms default views after boot without delaying `/api/health` (`Started in 5.60s`), while every mutation path (`DatasetImportService`) increments the generation counter atomically.
4. **Cold-Miss SQL Consolidation & Parallelism:** Eliminated duplicate `2.8s` scan in `Overview` and `7`-query loop in `DataQuality`, reducing uncached filter-miss latency (`city=Mumbai`) to **`535 ms`–`1,311 ms`**.
5. **HTTP Gzip Wire Compression:** Shrunk `/api/reports/summary` wire payload from **`32,524 B`** to **`8,226 B` (`−74.7%`)**.

---

## 6. Before-and-After Timings & 9. Frontend Performance Results

*(Measured in Headless Chrome CDP after fresh cold backend boot + background warmup, `Network.setCacheDisabled(true)` per route)*

| Route | Before Ready (ms) | After Ready (ms) | Speedup | Before LCP (ms) | After LCP (ms) | After FCP (ms) | After JS Wire (gzip) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `Landing (/)` | 3,979 | **1,351** | **2.9x** | 440 | **240** | 240 | 160,298 B |
| `Dashboard (/dashboard)` | 3,605 | **287** | **12.6x** | 3,488 | **276** | 116 | 283,872 B |
| `Night vs Day (/night-vs-day)` | 2,438 | **366** | **6.7x** | 2,364 | **280** | 96 | 284,998 B |
| `Cities (/cities)` | 2,588 | **477** | **5.4x** | 2,552 | **416** | 156 | 283,185 B |
| `Unit Economics (/unit-economics)` | 3,283 | **479** | **6.9x** | 3,236 | **368** | 92 | 285,419 B |
| `Experiment (/experiment)` | 2,158 | **409** | **5.3x** | 2,136 | **280** | 104 | 284,873 B |
| `Customers (/customers)` | 8,214 | **930** | **8.8x** | 7,588 | **308** | 100 | 284,040 B |
| `Data Quality (/data-quality)` | 4,009 | **331** | **12.1x** | 3,988 | **272** | 80 | 287,005 B |
| `Reports (/reports)` | 6,990 | **329** | **21.2x** | 6,940 | **284** | 92 | 285,601 B |

- **All 9 routes now achieve LCP `< 420 ms` (target `< 2,500 ms`) and FCP `< 245 ms`.**
- **SPA Tab Navigation Click Latency (`/dashboard` → `/cities` → `/unit-economics` → `/experiment` → `/dashboard`):**
  - `/dashboard → /cities`: **`102 ms`**
  - `/cities → /unit-economics`: **`126 ms`**
  - `/unit-economics → /experiment`: **`120 ms`**
  - `/experiment → /dashboard` (cached return): **`108 ms`**

---

## 7. API Benchmark Results & 8. SQL Query Benchmark Results

### Cold-Miss Filter Queries (`city=Mumbai&period=POST_LAUNCH`) vs Warm Cache

| Endpoint | Previous Baseline Avg (ms) | After Cold-Miss (`Mumbai`) (ms) | After Warm Cache (ms) |
|---|---:|---:|---:|
| `/api/dashboard/overview` | 2,165.0 *(unfiltered)* | **535** | **11 – 13** |
| `/api/analytics/contribution-margin` | 810.3 | **15** | **11 – 12** |
| `/api/analytics/margin-by-city` | 1,805.7 | **819** | **11 – 14** |
| `/api/customers/behavior` | 3,655.0 | **1,311** | **12 – 15** |
| `/api/data-quality/summary` | 4,024.0 | **13** *(warmed)* | **11** |

- **Concurrent Request Burst Test (`5` simultaneous uncached city/week/arm analytical endpoints):** All `5` returned `HTTP 200` within **`550 ms` – `1,069 ms`** (`7,202 ms` total including PowerShell job setup).
- **SQL `EXPLAIN ANALYZE` Finding:** Primary filter queries use `idx_orders_post_status_night` (`ref`), `uq_refunds_order_id` (`eq_ref`, `Using index`), and `idx_orders_customer_post_night` (`ref`). Removing the duplicate `totals` scan inside `getOverview()` eliminated the redundant `2,816.3 ms` MySQL `idx_orders_post_status_night` pass.

---

## 10. Regression Test Results

- **Backend JUnit 5 Suite (`mvn -B -o clean package`):** **`30 / 30` tests passed** (`0` failures, `0` errors, `0` skipped), covering `DataCleaningRulesTest` (4), `DataIngestionControllerTest` (7), `AnalyticsFilterTest` (3), `DatasetStorageAndRetryTest` (12), `ExperimentStatisticsTest` (4), and `AiAnalyticsServiceTest` (`8` Phase-9 prompts).
- **Frontend Production Build (`npm run build`):** **`vite build` exited `0`** (`2698` modules transformed; entry bundle **`44.70 kB` / `13.02 kB` gzip**).
- **Cold Backend Boot Time:** Tomcat ready + `/api/health UP` in **`5.60s`** app start (`7,734 ms` first HTTP health response); background cache warmup finished all `15` default endpoints in **`11,365 ms`** without blocking incoming user requests.

---

## 11. Remaining Performance Limitations

1. **Cold Filter Combinations Across 173k Compressed InnoDB Rows:** Uncached ad-hoc filter combinations (e.g., first-time `city=Gurugram&week=12&experimentGroup=control` before cache population) still scan compressed `KEY_BLOCK_SIZE=4` InnoDB pages (~`500–1,300 ms` locally, potentially `1.5–3.0s` over cross-region TiDB Cloud TLS). If cold arbitrary-filter volume ever grows 10x, pre-aggregated `(operating_date, city, hour_band, experiment_group)` summary tables refreshed atomically during `DatasetImportService` would eliminate even first-visit SQL latency.
2. **Chart Vendor Parse Size (`447.97 kB` raw / `118.12 kB` gzip):** `Recharts` + `d3`/`victory-vendor` stays the largest single browser chunk (`118.12 kB` gzipped), though cleanly split away from the initial app shell and `LandingPage` so it downloads once and remains browser-cached across deployments.
3. **Cold Serverless Container Wake-Up (Railway Free Tier):** While application warmup completes asynchronously, if Railway suspends an idle container, the platform cold-start JVM boot (~`5.6–7.7s`) still precedes `/api/health` on the first request after sleep unless kept alive or upgraded to always-on replicas.
