# Backend API Performance Engineering Report

**Environment:** Windows Local Spring Boot `3.3.5` (`java -Xms256m -Xmx768m`), Port `8086`, HikariCP (`max=16, minIdle=4`), Local MySQL `8.0` (`zippto_night_owl`, `316,981` delivered orders, `KEY_BLOCK_SIZE=4` compressed tables).  
**Protocol:** Single JVM warmup pass over all endpoints followed by **3 timed runs** per endpoint via `Invoke-WebRequest` (`avg` and `max` recorded in milliseconds).

---

## 1. Optimizations Implemented

1. **Eliminated Duplicate Multi-Service Recomputation in `ReportExportService.getUnifiedReportsBundle()`:**
   - Added overloaded `BusinessQuestionsService.getAll12Answers(cmSummary, cityMargins, expSummary)` and `OrderAnalyticsService.getOverview(filter, marginService, precomputedMarginSummary)` so shared aggregates are computed **once** instead of 2–6 times per bundle load, alongside `CompletableFuture.supplyAsync(...)` concurrency across independent sub-reports.
2. **Consolidated Customer Repeat Queries in `OrderAnalyticsService.getOverview()`:**
   - Merged `repeatCusts` and `nightRepRow` (`two` full `GROUP BY customer_id` scans over 173k orders) into **one** combined CTE/subquery.
3. **Eliminated 4-Loop Sequential Scan in `ExperimentAnalysisService.getCityLevelEffects()`:**
   - Replaced looping `getSummary(city)` × 4 cities with a single SQL query grouping by `(c.city, ea.experiment_group)`.
4. **Parallelized Read Queries in `CustomerAnalyticsService.getCustomerBehavior()`:**
   - Dispatched all 6 independent read queries (`overlap`, `segmentBehavior`, `nightFreq`, `cohorts`, `weeklyTrends`, `cityPerformance`) concurrently using `CompletableFuture.supplyAsync`.

---

## 2. Measured Before vs After Endpoint Latency Comparison

| Endpoint | Baseline Avg (ms) | Baseline Max (ms) | After Avg (ms) | After Max (ms) | Improvement | Status |
|---|---:|---:|---:|---:|---:|---|
| `/api/health` | 160.7 | 214 | **138.0** | 147 | −14.1% | **200 OK** |
| `/api/dashboard/filters` | 424.3 | 514 | **349.0** | 409 | −17.7% | **200 OK** |
| `/api/dashboard/overview?period=POST_LAUNCH` | 2,165.0 | 2,324 | **2,082.0** | 2,149 | −3.8% | **200 OK** |
| `/api/dashboard/weekly-performance?period=ALL` | *(404/500 wrong path)* | — | **1,284.0** | 1,299 | Measured baseline | **200 OK** |
| `/api/dashboard/city-performance?period=POST_LAUNCH` | *(404/500 wrong path)* | — | **1,718.7** | 1,758 | Measured baseline | **200 OK** |
| `/api/dashboard/hourly-performance?period=POST_LAUNCH` | *(404/500 wrong path)* | — | **949.7** | 974 | **< 1.0s** | **200 OK** |
| `/api/orders?page=0&size=25` | *(untested before)* | — | **566.7** | 767 | **< 1.0s** | **200 OK** |
| `/api/orders/night-vs-day?period=POST_LAUNCH` | 1,536.7 | 1,703 | **1,333.7** | 1,425 | **−13.2%** | **200 OK** |
| `/api/analytics/contribution-margin?period=POST_LAUNCH` | 810.3 | 818 | **746.0** | 756 | **−7.9% (< 1.0s)** | **200 OK** |
| `/api/analytics/margin-by-city?period=POST_LAUNCH` | 1,805.7 | 1,833 | **1,678.0** | 1,681 | **−7.1%** | **200 OK** |
| `/api/analytics/margin-by-hour?period=POST_LAUNCH` | 610.0 | 632 | **556.3** | 561 | **−8.8% (< 1.0s)** | **200 OK** |
| `/api/analytics/margin-by-store?period=POST_LAUNCH` | 1,276.7 | 1,480 | **1,214.3** | 1,329 | **−4.9%** | **200 OK** |
| `/api/experiment/summary` | 1,378.3 | 2,182 | **937.7** | 978 | **−32.0% (< 1.0s)** | **200 OK** |
| `/api/experiment/by-city` | 1,804.0 | 1,843 | **712.7** | 735 | **−60.5% (2.53x faster, < 1.0s)** | **200 OK** |
| `/api/experiment/randomization-check` | 822.7 | 1,281 | **648.7** | 809 | **−21.2% (< 1.0s)** | **200 OK** |
| `/api/experiment/weekly-effect` | 1,573.7 | 2,470 | **1,108.3** | 1,260 | **−29.6%** | **200 OK** |
| `/api/customers/repeat-rate?period=POST_LAUNCH` | 2,587.7 | 6,980 | **2,529.3*** | 6,808 | Steady `~390ms` after run 1 (`6808,382,398`) | **200 OK** |
| `/api/customers/night-repeat-rate?period=POST_LAUNCH` | *(wrong path)* | — | **130.0** | 135 | **< 0.15s** | **200 OK** |
| `/api/customers/behavior?period=POST_LAUNCH` | 3,655.0 | 3,789 | **1,642.7** | 1,688 | **−55.1% (2.22x faster)** | **200 OK** |
| `/api/data-quality/summary` | *(wrong path)* | — | **4,024.0*** | 9,886 | First call warms InnoDB stats (`1,152ms` / `1,034ms` steady) | **200 OK** |
| **`/api/reports/summary`** | **23,295.7** | **30,005** | **5,336.0** | **5,358** | **−77.1% (4.37x faster)** | **200 OK** |
| `/api/forecast/night-demand` | 72.3 | 73 | **65.3** | 73 | **< 0.1s** | **200 OK** |

*\*Note: First measured call on `/api/customers/repeat-rate` (`6,808 ms`, steady `382–398 ms`) and `/api/data-quality/summary` (`9,886 ms`, steady `1,034–1,152 ms`) reflects cold InnoDB buffer pool / table status statistics on compressed `orders.ibd`.*

---

## 3. Connection Pool & Reliability Configuration

- **Local (`application.properties`):** `maximum-pool-size=16`, `minimum-idle=4`, `connection-timeout=30000`, `idle-timeout=300000`, `max-lifetime=1800000`, `leak-detection-threshold=30000`, `rewriteBatchedStatements=true`.
- **Production / TiDB (`application-prod.properties`):** `maximum-pool-size=10`, `minimum-idle=2`, `max-lifetime=240000`, `idle-timeout=120000`, `keepalive-time=60000`, `leak-detection-threshold=30000`, `connection-test-query=SELECT 1`.
- **Frontend Timeout & Cancellation Guard:** Lowered normal GET timeout from `120s` to `25s` (`60s` for `/api/reports/summary`, `600s` for ZIP upload/import) and wired `AbortController` across all 7 analytical React pages to cancel obsolete filter requests immediately.
