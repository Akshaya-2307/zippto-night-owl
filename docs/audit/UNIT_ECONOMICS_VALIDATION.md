# Financial & Unit Economics Validation Report

**Authoritative Cost Sources:** `data/extracted/cost_sheet.json` & `data/extracted/cost_rider_by_hour.csv`  
**Audit Scope:** Full P&L build-up from raw CSV transactions through MySQL 8 SQL queries (`ContributionMarginService.java`) to UI displays & CSV exports.

---

## 1. Formula Verification

| Metric | Exact Verified Formula | Grain | Double-Counting Check |
|---|---|---|---|
| **Gross GMV** | `SUM(o.gmv)` (`status = 'DELIVERED'`) | Order | Excludes cancelled (`8,661`), test (`900`), and duplicate (`3,702`) rows |
| **Net GMV** | `SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0)` | Order 1:1 `refunds` | Unique constraint `uq_refunds_order_id` prevents 1:N fan-out |
| **Net Revenue** | `0.22 * (o.gmv - o.discount) + o.delivery_fee` | Order | Uses exact `packaging_costs.gross_margin_on_goods = 0.2200` |
| **Rider Payout** | `rc.rider_cost_per_order` joined on `o.order_hour` | Order | `00–03 = ₹58.00`; **`04–05 & 22–23 = ₹42.00`**; `06–21 = ₹34.00` |
| **Packaging Cost** | `₹7.00` per delivered order (`packaging_costs.packaging_cost_per_order`) | Order | Excludes cancelled/refunded duplicates |
| **Night Store Fixed Cost** | `SUM(store_night_costs.night_cost_inr)` (`896 × ₹2,300 = ₹20,60,800.00`) | Store × Operating Date | Includes ALL `16` night-enabled stores across all `56` post-launch nights |
| **Contribution Margin (CM)** | `Net Revenue - Rider Cost - Packaging Cost - Store Fixed Cost` | Segment / City / Hour | Pro-rated `₹575/store-hr` across 4 night hours for hour-band view (`4 × ₹515,200 = ₹20,60,800`) |

---

## 2. Post-Launch P&L Reconciliation (Weeks 9–16: `2026-09-28` to `2026-11-22` IST)

*Cross-verified 1:1 between raw CSVs (`baseline_audit.py`), MySQL 8 SQL (`ContributionMarginService`), and `GET /api/analytics/contribution-margin?period=POST_LAUNCH`.*

| P&L Line Item | Night (`00:00–03:59 IST`) | Day (`04:00–23:59 IST`) | Combined Post-Launch |
|---|---:|---:|---:|
| **Delivered Orders** | **29,343** (16.89%) | **144,383** (83.11%) | **173,726** (100.00%) |
| **Gross GMV** | ₹1,39,40,154.26 | ₹8,30,63,651.18 | ₹9,70,03,805.44 |
| (−) Linked Refunds | ₹3,78,998.28 (2.72%) | ₹15,03,782.75 (1.81%) | ₹18,82,781.03 (1.94%) |
| **= Net GMV** | ₹1,35,61,155.98 | ₹8,15,59,868.43 | ₹9,51,21,024.41 |
| (−) Discounts | ₹3,18,078.94 | ₹16,93,106.82 | ₹20,11,185.76 |
| (+) Delivery Fees Collected | ₹3,39,725.00 | ₹21,65,745.00 | ₹25,05,470.00 |
| **= Net Revenue** | **₹33,36,581.57** | **₹2,00,67,264.76** | **₹2,34,03,846.33** |
| (−) Rider Cost | ₹17,01,894.00 | ₹50,26,270.00 | ₹67,28,164.00 |
| (−) Packaging Cost (`₹7`/order) | ₹2,05,401.00 | ₹10,10,681.00 | ₹12,16,082.00 |
| **= Variable Contribution Margin (Before Fixed)** | **+₹14,29,286.57** (`+₹48.71/ord`) | **+₹1,40,30,313.76** (`+₹97.17/ord`) | **+₹1,54,59,600.33** (`+₹88.99/ord`) |
| (−) Night Store Fixed Cost (`896 × ₹2,300`) | ₹20,60,800.00 (`₹70.23/ord`) | ₹0.00 | ₹20,60,800.00 |
| **= Fully-Loaded Contribution Margin** | **−₹6,31,513.43** | **+₹1,40,30,313.76** | **+₹1,33,98,800.33** |
| **Contribution Margin / Order** | **−₹21.52** | **+₹97.17** | **+₹77.13** |

> **Audit Correction Resolved:** Earlier draft prose in `reports/business_analysis.md` Section 3.1 misstated Day Rider Cost as `₹49,09,022` (assuming flat `₹34` for `04–23 IST`) and Day GMV as `₹8,30,63,914.43`. Actual `cost_rider_by_hour.csv` charges `₹42` at `04–05` and `22–23 IST`, yielding exact SQL `Day Rider = ₹50,26,270.00` and `Day Net Rev = ₹2,00,67,264.76`, leaving `Day CM = +₹1,40,30,313.76` unchanged and now reconciled across all tables.

---

## 3. City & Hourly Night Profitability Breakdown

### A. City-Level Night P&L (`₹5,15,200.00` Fixed Cost / City = `4 Stores × 56 Nights × ₹2,300`)

| City | Night Orders | Variable CM | Var CM / Ord | Fixed Cost | Night CM | Night CM / Ord | Break-Even Orders | Volume Gap |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **Bengaluru** | 10,070 | +₹4,97,384.28 | ₹49.39 | ₹5,15,200.00 | −₹17,815.72 | **−₹1.77** | 10,431 | +361 (+3.6%) |
| **Mumbai** | 8,973 | +₹4,30,778.42 | ₹48.01 | ₹5,15,200.00 | −₹84,421.58 | **−₹9.41** | 10,731 | +1,758 (+19.6%) |
| **Gurugram** | 5,239 | +₹2,49,820.05 | ₹47.68 | ₹5,15,200.00 | −₹2,65,379.95 | **−₹50.65** | 10,804 | +5,565 (+106.2%) |
| **Hyderabad** | 5,061 | +₹2,51,303.83 | ₹49.65 | ₹5,15,200.00 | −₹2,63,896.17 | **−₹52.14** | 10,376 | +5,315 (+105.0%) |
| **All Night Stores** | **29,343** | **+₹14,29,286.57** | **₹48.71** | **₹20,60,800.00** | **−₹6,31,513.43** | **−₹21.52** | **42,308** | **+12,965 (+44.2%)** |

### B. Night Hourly Economics (`₹5,15,200` Equal Store-Hour Fixed Allocation)

| Hour Window (IST) | Orders | Variable CM | Var CM / Ord | Fixed Allocated | Net CM | CM / Ord | On-Time % |
|---|---:|---:|---:|---:|---:|---:|---:|
| `00:00–01:00` | 12,281 | +₹5,99,957.61 | +₹48.85 | ₹5,15,200.00 | **+₹84,757.61** | **+₹6.90** | 80.93% |
| `01:00–02:00` | 8,796 | +₹4,23,932.93 | +₹48.20 | ₹5,15,200.00 | −₹91,267.07 | −₹10.38 | 80.12% |
| `02:00–03:00` | 5,303 | +₹2,59,490.41 | +₹48.93 | ₹5,15,200.00 | −₹2,55,709.59 | −₹48.22 | 79.37% |
| `03:00–04:00` | 2,963 | +₹1,45,905.62 | +₹49.24 | ₹5,15,200.00 | −₹3,69,294.38 | −₹124.64 | 80.02% |

---

## 4. Break-Even & Customer Segment Economics

- **Zero-Loss Flat Delivery Fee at Current Volume (`29,343` orders):** Pre-fee variable margin per night order = `₹37.13`, while fixed store cost per order = `₹70.23` → requires **₹33.10/order** flat delivery fee (vs `₹11.58` blended actual or `₹25.00` control) if order volume & store count remain unchanged.
- **Customer Segment Variable Contribution Margin (Post-Launch, Pre-Fixed):**
  - `Day Only` (`28,612` users, `113,541` orders): Net Rev `₹1,57,83,041.49`, Variable CM **`₹1,10,36,060.49`** (`₹385.71/user`, `₹97.20/order`).
  - `Both Night & Day` (`7,740` users, `56,172` orders): Net Rev `₹71,68,425.81`, Variable CM **`₹42,32,005.81`** (**`₹546.77/user`** highest LTV, `₹75.34/order`).
  - `Night Only` (`1,228` users, `4,013` orders): Net Rev `₹4,52,379.04`, Variable CM **`₹1,91,534.04`** (`₹155.97/user`, `₹47.73/order`).
