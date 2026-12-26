# API Documentation – Zippto Night Owl Analytics

Base URL: `http://localhost:8085/api`
All analytics endpoints accept optional global query parameters:
`city`, `startDate` (`YYYY-MM-DD`), `endDate` (`YYYY-MM-DD`), `week` (`1–16`), `hourBand` (`00:00-01:00`, `01:00-02:00`, `02:00-03:00`, `03:00-04:00`, `DAY`), `nightDay` (`ALL|NIGHT|DAY`), `experimentGroup` (`ALL|free_delivery|control`), `storeId`, `period` (`POST_LAUNCH|PRE_LAUNCH|ALL`).

## Health & Data Ingestion
- `GET /health` — Verifies Spring Boot + MySQL 8 connectivity and dataset readiness.
- `POST /data/import?confirm=true` — Staged validation + atomic transactional import from `zippto.dataset.dir`. Requires confirmation (`confirm=true` or `X-Zippto-Confirm: true`, plus `X-Admin-Key` when configured).
- `POST /data/upload?confirm=true` — Safely extracts uploaded `.zip` (zip-slip & 500 MB zip-bomb protected), validates all files, and runs staged ingestion.
- `GET /data/import-status` — Returns latest `import_runs` row, running flag, `progressPct`, and `currentStage`.
- `GET /data/import-history` — Returns the 20 most recent import runs.

## Data Quality
- `GET /data-quality/summary` — Live reconciliation counts, city variants, source breakdown.
- `GET /data-quality/issues` — Issue-only subset of audit logs.
- `GET /data-quality/cleaning-log` — Full `data_quality_logs` audit entries.

## Dashboard & 12 Business Questions
- `GET /dashboard/filters` — Distinct cities, stores, weeks, hour bands, experiment arms, date bounds.
- `GET /dashboard/overview` — Executive KPI summary (orders, gross/net GMV, net revenue, AOV, CM, night share, SLA, night repeat rate).
- `GET /dashboard/city-performance` — City ranking & full P&L.
- `GET /dashboard/hourly-performance` — 24-hour operational metrics.
- `GET /dashboard/weekly-performance` — 16-week orders, GMV, Net Revenue, SLA, night share, and WoW growth %.
- `GET /dashboard/business-questions` — All 12 official business questions with SQL & API metadata.

## Orders & Revenue
- `GET /orders` — Paginated order drill-down (`page`, `size`, `search` + global filters).
- `GET /orders/summary` — Overall order counts and IST date range.
- `GET /orders/night-vs-day` — Side-by-side night vs day KPIs (including repeat rate per segment).
- `GET /analytics/gmv` — Gross GMV, refunds, and ranked net GMV by city.
- `GET /analytics/aov` — AOV by segment and city.
- `GET /analytics/refunds` — Refund rates by segment and city (parent-order attribution).

## Unit Economics & Simulator
- `GET /analytics/contribution-margin` — Full P&L including store-night fixed costs.
- `GET /analytics/margin-by-city` — City-level night/day contribution margins, SLA, refund %, repeat %.
- `GET /analytics/margin-by-hour` — Hourly and hour-band profitability.
- `GET /analytics/margin-by-store` — All 28 stores with night-enabled P&L.
- `POST /analytics/what-if` — JSON body: `{ riderCostChangePct, deliveryFeeInr, discountPctChange, nightVolumeChangePct, storeCostChangePct, city }`.

## Customers & Delivery
- `GET /customers/repeat-rate` — Registered & active customer repeat rate.
- `GET /customers/night-repeat-rate` — Q8 night repeat rate + by city.
- `GET /customers/behavior` — Night/day overlap, segment comparison, frequency distribution, weekly customer trends, city customer performance, weekly night cohorts.
- `GET /delivery/on-time-performance` — On-time % by segment, city, and hour.

## Experiment (ITT)
- `GET /experiment/summary?city=` — Full ITT summary, Welch t-tests, z-tests, 95% CIs, effect sizes.
- `GET /experiment/by-city` — City-level ITT treatment effects across Bengaluru, Mumbai, Gurugram, Hyderabad.
- `GET /experiment/randomization-check` — SRM chi-square, city balance, pre-treatment Weeks 1–8 balance.
- `GET /experiment/significance?city=` — Array of hypothesis test records.
- `GET /experiment/weekly-effect?city=` — Weekly lift & conversion Weeks 9–16.

## Forecast, AI & Reports
- `GET /forecast/night-demand?city=` — 28-day OLS trend + day-of-week forecast (`FORECAST`).
- `POST /ai/ask` — JSON body: `{ "question": "..." }`. Grounded DB-backed responses with supporting metrics.
- `GET /reports/summary` — Unified bundle for all 6 management reports + 12 business questions.
- `GET /reports/export/csv?type=` — Downloadable CSV for `questions`, `executive`, `business`, `cities`, `unit-economics`, `experiment`, or `data-quality`.
