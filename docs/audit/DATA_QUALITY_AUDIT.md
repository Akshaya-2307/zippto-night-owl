# Data Quality & Integrity Audit Report

**Verification Method:** Independent Python streaming audit across raw files in `data/extracted/` cross-checked against live MySQL 8 tables (`zippto_night_owl`) and `/api/data-quality/summary`.

---

## 1. Source Dataset Inventory

| File | Verified Record Count | Grain / Role | Referential Integrity |
|---|---:|---|---|
| `orders.csv` | **340,249** raw rows | Fact transactions (`app` IST + `legacy_pos` UTC) | `0` missing customer, store, or rider foreign keys after test exclusion |
| `customers.csv` | **42,000** rows | Customer dimension (`customer_id`, `city`, `signup_date`) | `100%` loaded |
| `stores.csv` | **28** rows (`16` `night_enabled = 1`) | Dark store dimension (`7` stores × `4` cities; `4` night stores/city) | `100%` loaded |
| `riders.csv` | **240** rows (`60` riders × `4` cities) | Delivery partner dimension | `100%` loaded |
| `experiment_assignment.csv` | **42,000** rows | Randomized arm mapping (`free_delivery` vs `control`) | 1:1 with `customers.csv` (`0` missing customers) |
| `cost_rider_by_hour.csv` | **24** rows (`hours 0–23`) | Hourly rider payout (`₹58` `00–03`, `₹42` `04–05 & 22–23`, `₹34` `06–21`) | Exact match across all 24 hours |
| `cost_sheet.json` | **3** constants | `gross_margin_on_goods = 0.22`, `packaging = 7.0`, `store_night = 2300.0` | Seeded into `packaging_costs` |

---

## 2. Reconciled Cleaning Waterfall

| Stage | Delta / Count | Running Total | Deterministic Cleaning Rule |
|---|---:|---:|---|
| Raw `orders.csv` rows ingested | — | **340,249** | Raw CSV read cleanly; header schema validated prior to staging |
| Duplicate `order_id` rows removed | **−3,702** | **336,547** | Deduped by canonical `order_id` after city normalization & UTC→IST conversion (`1,133` exact full-row duplicates + `2,569` normalization variants) |
| Unique QA test rows removed | **−900** | **335,647** | Excluded `is_test = True`, `C_TEST_QA` / `TEST_*` identifiers (`870` `DELIVERED` + `30` `CANCELLED`; `917` raw before dedup) |
| Refund rows extracted (`status = REFUNDED`, `-R` suffix) | **−10,005** | **325,642** | Extracted into `refunds` table (`abs(gmv) = ₹33,74,553.45`); **100% matched 1:1** to cleaned non-test delivered parent `order_id` (**`0` orphans**) |
| Cancelled orders kept for operational audit only | **−8,661** | **316,981** | Excluded from delivered revenue/KPI views (`status = 'CANCELLED'` retained in `orders`) |
| **Final Cleaned `DELIVERED` Analytical Population** | — | **316,981** | **`143,255` Pre-Launch (W1–W8)** + **`173,726` Post-Launch (W9–W16: `29,343` Night + `144,383` Day)** |

---

## 3. Specific Data Quality Issues Audited & Verified

### A. UTC Timestamp Misclassification (`legacy_pos`)
- **Affected Rows:** **`102,224`** raw rows in `orders.csv` carry trailing `Z` (`source_system = 'legacy_pos'`), representing **`97,924`** deduplicated non-test non-refund rows.
- **Root Cause:** Mixed source systems (`app` logs local IST; `legacy_pos` emits ISO-8601 UTC `...Z`).
- **Correction Rule:** `DataCleaningRules.parseToIst()` shifts UTC timestamps by `+05:30` to IST prior to computing `order_hour`, `operating_date`, `week_number`, `is_night`, and `is_post_launch`.

### B. City Spelling Variants
- **Affected Rows (`97,894` normalized across clean delivered + cancelled rows):**

| Raw Variant Observed | Canonical City | Clean Rows Corrected |
|---|---|---:|
| `Bombay` | `Mumbai` | 15,011 |
| `mumbai` | `Mumbai` | 14,897 |
| `bengaluru ` (lowercase / trailing whitespace) | `Bengaluru` | 11,111 |
| `Bangalore` | `Bengaluru` | 11,067 |
| `BLR` | `Bengaluru` | 11,005 |
| `Gurgaon` | `Gurugram` | 8,793 |
| `gurugram` | `Gurugram` | 8,705 |
| `hyderabad ` (lowercase / trailing whitespace) | `Hyderabad` | 8,679 |
| `Hyd` | `Hyderabad` | 8,626 |

### C. Refund Boundary & Financial Integrity Checks
- **Orphan Refunds:** `0` (`10,005 / 10,005` `-R` rows stripped to exact parent `order_id` existing in cleaned `DELIVERED` `orders`).
- **Negative Non-Refund Financials:** `0` rows with negative `gmv`, `discount`, or `delivery_fee` among non-refund orders.
- **Attribution Rule:** All analytical SQL joins `refunds r ON r.order_id = o.order_id`, guaranteeing refunds always attribute to the parent order's IST date, hour, and city rather than refund timestamp.

### D. Zero-Order Store-Nights Completeness
- All `16` night-enabled stores × `56` post-launch nights = **`896` rows** populated in `store_night_costs` (`₹2,300/night = ₹20,60,800.00`), preventing silent omission of idle store-night overhead.
