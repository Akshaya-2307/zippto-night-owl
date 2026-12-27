# Zippto Night Owl – Final Business Analysis & Submission Report

**Dataset:** `zippto_night_owl_v1.1.zip` (16 weeks: `2026-08-03` to `2026-11-22` IST; Night Owl Launch: `2026-09-28 00:00:00` IST / Week 9)
**Cost Definitions (`cost_sheet.json` & `cost_rider_by_hour.csv`):**
- `Net Revenue = 0.22 × (GMV − Discount) + Delivery Fee`
- `Contribution Margin = Net Revenue − Rider Cost (₹58/order 00–03 IST; ₹42/order 04–05 & 22–23 IST; ₹34/order 06–21 IST) − Packaging Cost (₹7/order) − Store-Night Fixed Cost (₹2,300 per night-enabled store-night across all 16 stores, including zero-order store-nights)`
- **Night Definition:** Orders placed `00:00:00` to `03:59:59` IST (after UTC → IST `+05:30` normalization).
- **On-Time Definition:** `delivered_minutes <= promised_minutes` (`15 min` Night SLA, `10 min` Day SLA).

---

## 1. Executive Summary

Zippto launched **Night Owl** (00:00–04:00 IST delivery across 16 night-enabled stores in Bengaluru, Mumbai, Gurugram, and Hyderabad) on **28 September 2026 (Week 9)** alongside a randomized free-delivery experiment (`42,000` assigned customers). Across all 16 weeks (`340,249` raw rows), staged ingestion yielded **`316,981` cleaned delivered orders** (`143,255` pre-launch in Weeks 1–8; `173,726` post-launch in Weeks 9–16, comprising **`29,343` night** and **`144,383` day** orders).

Since launch, Night Owl accounts for **`16.89%`** of delivered orders and demonstrates real customer repeat loyalty (**`85.72%`** night repeat rate among night buyers; **`86.31%`** daytime overlap). However, overall night operations lost **`−₹6,31,513.43` (`−₹21.52/order`)** over the 8-week post-launch period versus daytime **`+₹1,40,30,313.76` (`+₹97.17/order`)**.

Critically, losses are **not uniform**:
1. **`00:00–01:00 IST`** (`12,281` orders) is **already profitable at `+₹6.90/order` (`+₹84,757.61`)**, whereas **`02:00–04:00 IST`** (`8,266` orders) generates **`−₹6,25,003.97`** (`99.0%` of total night losses).
2. **Hyderabad (`−₹52.14/order`)** and **Gurugram (`−₹50.65/order`)** account for **`−₹5,29,276.12` (`83.8%` of total night losses)** due to low order density against `₹5,15,200/city` fixed store-night burn.
3. The **free-delivery experiment (`₹0` vs `₹25`)** increased night orders per assigned user by **`+14.85%`** (`0.746706` vs `0.650129`, `p < 0.0001`), **yet destroyed variable margin per assigned user by `−30.96%`** (`₹27.82` vs `₹40.30`, `−₹12.48/user`, `p < 0.0001`) without increasing basket size (`p = 0.7072`), and its volume lift decayed completely to **`−0.03%`** by Week 16.

**Verdict:** **RESTRUCTURE & REPRICE — Discontinue unconditional `₹0` night delivery immediately, restrict `02:00–04:00 IST` low-density hours, and consolidate dark stores in Hyderabad and Gurugram rather than shutting down Night Owl outright.**

---

## 2. Data Quality Reconciliation

Raw dataset files (`orders.csv`, `customers.csv`, `stores.csv`, `riders.csv`, `experiment_assignment.csv`, `cost_rider_by_hour.csv`, `cost_sheet.json`) were validated in staging before atomic MySQL replacement (`import_runs` audit log):

| Reconciliation Stage | Row Count | Disposition & Rule Applied |
|---|---:|---|
| Raw `orders.csv` rows ingested | **340,249** | Mixed `app` (IST) and `legacy_pos` (UTC), duplicates, test rows, refunds, cancelled orders |
| Duplicate `order_id` rows removed | **−3,702** | `1,133` exact duplicates + `2,569` variants differing by city spelling (`1,022`), UTC/IST timestamp (`775`), or both (`772`) |
| Deduplicated unique `order_id`s | **336,547** | `317,851` `DELIVERED`, `10,005` `REFUNDED`, `8,691` `CANCELLED` |
| QA test orders removed (`is_test = True`, `C_TEST_QA`) | **−900** | `870` `DELIVERED` + `30` `CANCELLED` unique test rows (`917` raw incl. `17` duplicates); zero foreign-key orphans remain |
| Negative refund rows extracted to `refunds` table | **−10,005** | `100%` end in `-R`, `100%` negative GMV, `100%` link 1:1 to a valid cleaned non-test delivered parent `order_id` |
| Cancelled orders retained for audit only | **−8,661** | Excluded from delivered analytical metrics |
| **Final Cleaned `DELIVERED` Orders** | **316,981** | **`143,255` pre-launch (W1–W8)** + **`173,726` post-launch (W9–W16: `29,343` night + `144,383` day)** |

### Key Cleaning Safeguards
- **City spelling normalization:** Standardized 13 raw variants (`BLR`, `Bangalore`, `bengaluru `, `Bombay`, `mumbai`, `Gurgaon`, `gurugram`, `Hyd`, `hyderabad `) to canonical `Bengaluru`, `Mumbai`, `Gurugram`, `Hyderabad`.
- **UTC → IST (`+05:30`) conversion:** Detected **`102,224`** raw rows stamped in UTC (`legacy_pos`). Converting UTC to IST prevented **`12,164`** post-launch delivered `legacy_pos` orders from being misclassified between night and day.
- **Parent-order refund attribution:** Joined `refunds.order_id = orders.order_id` so the **`4,303`** refunds whose timestamp crossed midnight (`night/day` boundary) and **`33`** crossing `2026-09-28` always attribute to the parent order's IST date, hour, and city.
- **Store-night fixed cost completeness:** Seeded all `16 night-enabled stores × 56 post-launch nights = 896` rows in `store_night_costs` (`₹2,300/night = ₹20,60,800.00`), ensuring any zero-order store-nights are still charged.

---

## 3. Unit Economics (Post-Launch: Weeks 9–16)

### 3.1 Overall Night vs Day P&L (`cost_sheet.json`)

| P&L Line Item | Night (`00:00–03:59 IST`) | Day (`04:00–23:59 IST`) | Combined Post-Launch |
|---|---:|---:|---:|
| **Delivered Orders** | **29,343** (16.89%) | **144,383** (83.11%) | **173,726** (100.0%) |
| **Gross GMV** | ₹1,39,40,154.26 | ₹8,30,63,651.18 | ₹9,70,03,805.44 |
| (−) Refunds (`refund_amount`) | ₹3,78,998.28 (2.72%) | ₹15,03,782.75 (1.81%) | ₹18,82,781.03 (1.94%) |
| **= Net GMV** | ₹1,35,61,155.98 | ₹8,15,59,868.43 | **₹9,51,21,024.41** |
| (−) Discounts | ₹3,18,078.94 | ₹16,93,106.82 | ₹20,11,185.76 |
| (+) Delivery Fees Collected | ₹3,39,725.00 | ₹21,65,745.00 | ₹25,05,470.00 |
| **= Net Revenue** `[22%×(GMV−Disc)+Fee]` | **₹33,36,581.57** | **₹2,00,67,264.76** | **₹2,34,03,846.33** |
| (−) Rider Cost (`cost_rider_by_hour.csv`) | ₹17,01,894.00 | ₹50,26,270.00 | ₹67,28,164.00 |
| (−) Packaging Cost (`₹7`/order) | ₹2,05,401.00 | ₹10,10,681.00 | ₹12,16,082.00 |
| (−) Store-Night Fixed Cost (`896 × ₹2,300`) | ₹20,60,800.00 | ₹0.00 | ₹20,60,800.00 |
| **= Contribution Margin (Total)** | **−₹6,31,513.43** | **+₹1,40,30,313.76** | **+₹1,33,98,800.33** |
| **Margin per Order (before fixed)** | **+₹48.71** | **+₹97.17** | **+₹88.99** |
| **Margin per Order (fully loaded)** | **−₹21.52** | **+₹97.17** | **+₹77.13** |

*(Note: Rider payout per order uses `cost_rider_by_hour.csv` joined on `order_hour`: hours `00–03` = `₹58.00`; hours `04–05` & `22–23` = `₹42.00`; hours `06–21` = `₹34.00`. In `ContributionMarginService`, total store-night fixed cost sums all `896` rows of `store_night_costs`.)*

### 3.2 City-Level Night Unit Economics (`₹5,15,200.00` Fixed Cost per City)

| City | Night Stores × Nights | Night Orders | Net Revenue | Rider Cost | Packaging | Store-Night Fixed | Night CM (Total) | Night CM / Order |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **Bengaluru** | 4 × 56 = 224 | 10,070 | ₹11,51,934.28 | ₹5,84,060.00 | ₹70,490.00 | ₹5,15,200.00 | −₹17,815.72 | **−₹1.77** |
| **Mumbai** | 4 × 56 = 224 | 8,973 | ₹10,14,023.42 | ₹5,20,434.00 | ₹62,811.00 | ₹5,15,200.00 | −₹84,421.58 | **−₹9.41** |
| **Gurugram** | 4 × 56 = 224 | 5,239 | ₹5,90,355.05 | ₹3,03,862.00 | ₹36,673.00 | ₹5,15,200.00 | −₹2,65,379.95 | **−₹50.65** |
| **Hyderabad** | 4 × 56 = 224 | 5,061 | ₹5,80,268.83 | ₹2,93,538.00 | ₹35,427.00 | ₹5,15,200.00 | −₹2,63,896.17 | **−₹52.14** |

### 3.3 Hour-Band Night Unit Economics (Fixed Cost Allocated Equally: `₹5,15,200` / Hour Band)

| Hour Band (IST) | Night Orders | Net Revenue | Variable Costs (Rider + Pkg) | Allocated Store Fixed (`₹575`/store-hr) | Total CM | CM / Order | Assessment |
|---|---:|---:|---:|---:|---:|---:|---|
| **00:00–01:00** | 12,281 | ₹13,98,224.61 | ₹7,98,267.00 | ₹5,15,200.00 | **+₹84,757.61** | **+₹6.90** | Margin-Positive |
| **01:00–02:00** | 8,796 | ₹9,95,672.93 | ₹5,71,740.00 | ₹5,15,200.00 | −₹91,267.07 | −₹10.38 | Near Break-Even |
| **02:00–03:00** | 5,303 | ₹6,04,185.41 | ₹3,44,695.00 | ₹5,15,200.00 | −₹2,55,709.59 | −₹48.22 | Loss-Making |
| **03:00–04:00** | 2,963 | ₹3,38,498.62 | ₹1,92,595.00 | ₹5,15,200.00 | −₹3,69,294.38 | −₹124.64 | Deeply Loss-Making |

---

## 4. Official Answer Table: All 12 Business Questions

Every answer below reproduces verbatim SQL from [`database/analytical_queries.sql`](../database/analytical_queries.sql) and reconciles 1:1 with MySQL 8 and the Spring Boot REST endpoints.

| # | Business Question | Final Verified Answer | Actual SQL Query | Calculation Explanation |
|---|---|---|---|---|
| **Q1** | How many **delivered orders** are there after cleaning (all 16 weeks)? | **316,981** (`143,255` pre-launch + `173,726` post-launch) | <pre>SELECT COUNT(*) AS total_delivered_orders<br>FROM orders<br>WHERE status = 'DELIVERED';</pre> | Counts rows in `orders` where `status = 'DELIVERED'` after removing `3,702` duplicate rows, `900` unique `is_test` rows, `10,005` negative refund rows (moved to `refunds`), and `8,661` cancelled orders. |
| **Q2** | What is the **net GMV** (GMV minus refunds) by city since launch? Rank the cities. | **1. Bengaluru:** `₹3,21,23,771.74` (`58,749`)<br>**2. Mumbai:** `₹2,91,64,027.49` (`53,326`)<br>**3. Gurugram:** `₹1,70,17,372.66` (`31,009`)<br>**4. Hyderabad:** `₹1,68,15,852.52` (`30,642`) | <pre>SELECT o.city, COUNT(*) AS orders,<br>  ROUND(SUM(o.gmv), 2) AS gross_gmv,<br>  ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,<br>  ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS net_gmv<br>FROM orders o<br>LEFT JOIN refunds r ON r.order_id = o.order_id<br>WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1<br>GROUP BY o.city ORDER BY net_gmv DESC;</pre> | Joins `orders` (`status = 'DELIVERED'`, `is_post_launch = 1`) to `refunds` on parent `order_id` and subtracts `COALESCE(SUM(r.refund_amount), 0)` from `SUM(o.gmv)`, ranked descending by `net_gmv`. |
| **Q3** | What **share of orders** since launch are night orders (%)? | **16.89%** (`29,343` / `173,726`) | <pre>SELECT SUM(CASE WHEN is_night = 1 THEN 1 ELSE 0 END) AS night_orders,<br>  COUNT(*) AS total_post_launch_orders,<br>  ROUND(100.0 * SUM(CASE WHEN is_night = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS night_order_share_pct<br>FROM orders<br>WHERE status = 'DELIVERED' AND is_post_launch = 1;</pre> | Divides post-launch delivered orders placed in `00:00–03:59 IST` (`is_night = 1`) by total post-launch delivered orders (`× 100`). |
| **Q4** | What is the **average order value** (GMV) of night orders and of day orders since launch? | **Night:** `₹475.08` (`29,343` orders)<br>**Day:** `₹575.30` (`144,383` orders) | <pre>SELECT CASE WHEN is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,<br>  COUNT(*) AS orders,<br>  ROUND(SUM(gmv), 2) AS total_gmv,<br>  ROUND(AVG(gmv), 2) AS aov<br>FROM orders<br>WHERE status = 'DELIVERED' AND is_post_launch = 1<br>GROUP BY is_night;</pre> | Arithmetic mean of gross `gmv` (`SUM(gmv) / COUNT(*)`) across post-launch delivered orders grouped by `is_night`. |
| **Q5** | What is the **on-time %** (delivered within the promised minutes) for night and for day orders since launch? | **Night:** `80.31%` (`23,565` / `29,343`; 15m SLA)<br>**Day:** `66.58%` (`96,125` / `144,383`; 10m SLA) | <pre>SELECT CASE WHEN is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,<br>  COUNT(*) AS orders,<br>  SUM(CASE WHEN is_on_time = 1 THEN 1 ELSE 0 END) AS on_time_orders,<br>  ROUND(100.0 * SUM(CASE WHEN is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS on_time_pct<br>FROM orders<br>WHERE status = 'DELIVERED' AND is_post_launch = 1<br>GROUP BY is_night;</pre> | Percentage of post-launch delivered orders where `is_on_time = 1` (`delivered_minutes <= promised_minutes`). |
| **Q6** | What is the **contribution margin per order** for night and for day orders since launch (including store-nights with no orders)? | **Night:** `−₹21.52` (total `−₹6,31,513.43`)<br>**Day:** `+₹97.17` (total `+₹1,40,30,313.76`) | <pre>WITH cfg AS (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default'),<br>order_pnl AS (SELECT o.is_night, COUNT(*) AS order_count,<br>  SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee) AS net_revenue,<br>  SUM(rc.rider_cost_per_order) AS rider_cost, SUM(cfg.packaging_cost_per_order) AS packaging_cost<br>  FROM orders o CROSS JOIN cfg JOIN rider_costs rc ON rc.hour = o.order_hour<br>  WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1 GROUP BY o.is_night),<br>night_fixed AS (SELECT COALESCE(SUM(night_cost_inr), 0) AS total_store_night_cost FROM store_night_costs)<br>SELECT CASE WHEN p.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment, p.order_count,<br>  ROUND(p.net_revenue - p.rider_cost - p.packaging_cost - CASE WHEN p.is_night = 1 THEN nf.total_store_night_cost ELSE 0 END, 2) AS contribution_margin,<br>  ROUND((p.net_revenue - p.rider_cost - p.packaging_cost - CASE WHEN p.is_night = 1 THEN nf.total_store_night_cost ELSE 0 END) / p.order_count, 2) AS margin_per_order<br>FROM order_pnl p CROSS JOIN night_fixed nf;</pre> | Computes `SUM(0.22*(gmv−discount) + delivery_fee) − SUM(rider_cost) − SUM(₹7)` per segment, subtracts all `₹20,60,800` across `896` `store_night_costs` rows from `NIGHT`, and divides by segment orders. |
| **Q7** | Which **city** has the most negative contribution margin per night order? | **Hyderabad: `−₹52.14 / night order`** (`−₹2,63,896.17` on `5,061` orders)<br>*(Gurugram `−₹50.65`, Mumbai `−₹9.41`, Bengaluru `−₹1.77`)* | <pre>WITH cfg AS (SELECT gross_margin_on_goods, packaging_cost_per_order FROM packaging_costs WHERE config_key = 'default'),<br>city_orders AS (SELECT o.city, COUNT(*) AS night_orders,<br>  SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee) AS net_revenue,<br>  SUM(rc.rider_cost_per_order) AS rider_cost, SUM(cfg.packaging_cost_per_order) AS packaging_cost<br>  FROM orders o CROSS JOIN cfg JOIN rider_costs rc ON rc.hour = o.order_hour<br>  WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1 AND o.is_night = 1 GROUP BY o.city),<br>city_fixed AS (SELECT city, SUM(night_cost_inr) AS store_night_cost FROM store_night_costs GROUP BY city)<br>SELECT co.city, co.night_orders,<br>  ROUND(co.net_revenue - co.rider_cost - co.packaging_cost - cf.store_night_cost, 2) AS night_contribution_margin,<br>  ROUND((co.net_revenue - co.rider_cost - co.packaging_cost - cf.store_night_cost) / co.night_orders, 2) AS margin_per_night_order<br>FROM city_orders co JOIN city_fixed cf ON cf.city = co.city ORDER BY margin_per_night_order ASC;</pre> | Aggregates night Net Revenue, Rider Cost (`₹58`), and Packaging (`₹7`) by city, subtracts each city's `store_night_costs` (`4 stores × 56 nights × ₹2,300 = ₹5,15,200`), divides by city night orders, and sorts ascending. |
| **Q8** | What is the **night repeat rate**: of customers with at least one night order since launch, what % placed 2 or more? | **85.72%** (`7,687` repeaters / `8,968` night buyers) | <pre>WITH cust_night AS (<br>  SELECT customer_id, COUNT(*) AS night_order_cnt<br>  FROM orders WHERE status = 'DELIVERED' AND is_post_launch = 1 AND is_night = 1<br>  GROUP BY customer_id)<br>SELECT COUNT(*) AS night_customers,<br>  SUM(CASE WHEN night_order_cnt >= 2 THEN 1 ELSE 0 END) AS repeat_night_customers,<br>  ROUND(100.0 * SUM(CASE WHEN night_order_cnt >= 2 THEN 1 ELSE 0 END) / COUNT(*), 2) AS night_repeat_rate_pct<br>FROM cust_night;</pre> | Groups post-launch night delivered orders by `customer_id`, counts customers with `COUNT(*) >= 2`, and divides by distinct customers with `>= 1` night order. |
| **Q9** | What is the **refund rate** (refunded GMV as % of GMV) for night and for day orders since launch? | **Night: `2.72%`** (`₹3,78,998.28` / `₹1,39,40,154.26`)<br>**Day: `1.81%`** (`₹15,03,782.75` / `₹8,30,63,651.18`) | <pre>SELECT CASE WHEN o.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,<br>  ROUND(SUM(o.gmv), 2) AS total_gmv,<br>  ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunded_gmv,<br>  ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / SUM(o.gmv), 2) AS refund_rate_pct<br>FROM orders o LEFT JOIN refunds r ON r.order_id = o.order_id<br>WHERE o.status = 'DELIVERED' AND o.is_post_launch = 1<br>GROUP BY o.is_night;</pre> | Links `refunds.order_id = orders.order_id` so refund amounts inherit the parent order's IST segment, dividing `SUM(refund_amount)` by segment `SUM(gmv)` × `100`. |
| **Q10** | How many **duplicate order rows** did you remove? | **3,702** (`1,133` exact + `2,569` normalized city/UTC variants) | <pre>SELECT run_id, raw_row_count, duplicate_rows_removed, cleaned_delivered_count<br>FROM import_runs ORDER BY started_at DESC LIMIT 1;</pre> | Recorded during staged deduplication by `order_id` (`import_runs.duplicate_rows_removed`) after normalizing city strings and UTC timestamps. |
| **Q11** | How many **raw rows** have timestamps stamped in UTC? | **102,224** | <pre>SELECT run_id, raw_row_count, utc_raw_row_count<br>FROM import_runs ORDER BY started_at DESC LIMIT 1;</pre> | Counts raw CSV rows carrying ISO-8601 `...Z` UTC timestamps (`source_system = 'legacy_pos'`) logged in `import_runs.utc_raw_row_count`. |
| **Q12** | Experiment: how many **night orders per assigned user** did the free-delivery group and control group place since launch, and what is the % lift? | **Free Delivery:** `0.746706` (`15,754` / `21,098`)<br>**Control:** `0.650129` (`13,589` / `20,902`)<br>**Lift:** **`+14.85%`** (`+0.096577`, 95% CI `[+0.06696, +0.12619]`, `p < 0.0001`) | <pre>WITH user_night AS (SELECT ea.experiment_group, ea.customer_id, COUNT(o.order_id) AS night_orders<br>  FROM experiment_assignments ea<br>  LEFT JOIN orders o ON o.customer_id = ea.customer_id<br>    AND o.status = 'DELIVERED' AND o.is_post_launch = 1 AND o.is_night = 1<br>  GROUP BY ea.experiment_group, ea.customer_id)<br>SELECT experiment_group, COUNT(*) AS assigned_users, SUM(night_orders) AS total_night_orders,<br>  SUM(CASE WHEN night_orders > 0 THEN 1 ELSE 0 END) AS converted_users,<br>  ROUND(100.0 * SUM(CASE WHEN night_orders > 0 THEN 1 ELSE 0 END) / COUNT(*), 4) AS conversion_rate_pct,<br>  ROUND(SUM(night_orders) / COUNT(*), 6) AS night_orders_per_assigned_user<br>FROM user_night GROUP BY experiment_group;</pre> | Intention-to-Treat (ITT) `LEFT JOIN` from all `42,000` assigned customers (`experiment_assignments`) to post-launch night delivered orders, retaining zero-order assigned users in denominators. |

---

## 5. Experiment Analysis (Randomized Free-Delivery Evaluation)

### 5.1 Randomization Integrity: SRM, City Balance & Pre-Treatment Balance

- **Sample Ratio Mismatch (SRM):**
  - Assigned split (`N = 42,000`): **`21,098`** `free_delivery` (`50.23%`) vs **`20,902`** `control` (`49.77%`).
  - Expected 50/50 Pearson chi-square: **`χ² = 0.9147` (`df = 1`, `p = 0.3389`)** → **No SRM detected** (`p >= 0.05`).
- **City-Level Assignment Balance:**
  - Across all 4 cities (`χ² = 2.4062`, `df = 3`, **`p = 0.4925`**):

| City | `free_delivery` Users | `control` Users | Total Assigned | Treatment Share |
|---|---:|---:|---:|---:|
| **Bengaluru** | 7,255 | 7,119 | 14,374 | 50.47% |
| **Mumbai** | 6,387 | 6,254 | 12,641 | 50.53% |
| **Gurugram** | 3,729 | 3,798 | 7,527 | 49.54% |
| **Hyderabad** | 3,727 | 3,731 | 7,458 | 49.97% |

- **Pre-Treatment Balance (Weeks 1–8 Pre-Launch):**

| Baseline Metric (W1–W8) | `free_delivery` | `control` | Diff (T − C) | 95% CI | Test Stat | p-value | Balance Verdict |
|---|---:|---:|---:|---|---|---:|---|
| Pre-Launch Orders / Assigned User | 3.4076 | 3.4141 | −0.0065 (−0.19%) | [−0.0648, +0.0517] | Welch `t = −0.2202` | `0.8257` | **Balanced** |
| Pre-Launch GMV / Assigned User | ₹1,961.78 | ₹1,972.91 | −₹11.13 (−0.56%) | [−₹46.19, +₹23.93] | Welch `t = −0.6223` | `0.5337` | **Balanced** |
| Pre-Launch Active User Rate | 86.82% | 85.77% | +1.05 pp (+1.23%) | [+0.39, +1.71 pp] | `z = 3.1338` | `0.0017` | Minor baseline difference (+1.05 pp active share; order & GMV volumes balanced) |

### 5.2 Causal Intention-to-Treat (ITT) Effects vs Descriptive Comparisons

To preserve unbiased causal inference, **primary ITT denominators include ALL assigned users** (`21,098` `free_delivery` vs `20,902` `control`), including non-ordering users. Conditional buyer/order metrics (`Night AOV`, `Night Repeat Among Night Buyers`) are explicitly separated as **descriptive post-randomization comparisons** because conditioning on ordering can introduce selection bias.

#### A. Causal ITT Metrics (Denominator = All Assigned Users)

| Metric | `free_delivery` (`N=21,098`) | `control` (`N=20,902`) | Abs. Diff | % Lift | 95% CI | Test & p-value | Stat. Sig? |
|---|---:|---:|---:|---:|---|---|---|
| **Night Conversion Rate (%)** | 21.53% (`4,542`) | 21.18% (`4,426`) | +0.35 pp | +1.67% | [−0.43, +1.14 pp] | `z = 0.8829`, `p = 0.3773` | **No** |
| **Night Orders / Assigned User** | **0.746706** (`15,754`) | **0.650129** (`13,589`) | **+0.096577** | **+14.85%** | **[+0.06696, +0.12619]** | Welch `t = 6.3914`, `p < 0.0001` | **Yes** |
| **Total Orders / Assigned User (All Hours)** | **4.2006** (`88,625`) | **4.0714** (`85,101`) | **+0.1292** | **+3.17%** | **[+0.0635, +0.1949]** | Welch `t = 3.8559`, `p = 0.0001` | **Yes** |
| **Night Repeat Rate (All Assigned)** | 18.97% (`4,002`) | 17.63% (`3,685`) | +1.34 pp | +7.59% | [+0.60, +2.08 pp] | `z = 3.5475`, `p = 0.0004` | **Yes** |
| **Night Variable CM / Assigned User** | **₹27.82** | **₹40.30** | **−₹12.48** | **−30.96%** | **[−₹14.16, −₹10.80]** | Welch `t = −14.5740`, `p < 0.0001` | **Yes (Negative)** |
| **Total Variable CM / Assigned User** | ₹364.37 | ₹371.84 | −₹7.47 | −2.01% | [−₹13.77, −₹1.16] | Welch `t = −2.3199`, `p = 0.0204` | **Yes (Negative)** |

*(Allocated store-night fixed cost across 42,000 assigned users is `₹49.07/user` [`₹20,60,800 / 42,000`], making fully-loaded Night CM per assigned user **`−₹21.25`** in `free_delivery` vs **`−₹8.77`** in `control`.)*

#### B. Conditional / Descriptive Comparisons (Conditioned on Purchasing)

| Descriptive Metric (Conditioned Population) | `free_delivery` | `control` | Diff | % Lift | 95% CI | Test & p-value | Interpretation |
|---|---:|---:|---:|---:|---|---|---|
| **Night AOV** *(orders: `15,754` vs `13,589`)* | **₹475.54** (`SD ₹226.66`) | **₹474.54** (`SD ₹225.13`) | **+₹0.99** | **+0.21%** | **[−₹4.19, +₹6.18]** | Welch `t = 0.3756` (`df=28,767.3`), `p = 0.7072` | Null effect; waiving fee does **not** raise basket size |
| **Night Repeat Rate Among Night Buyers** *(`4,542` vs `4,426`)* | **88.11%** (`4,002`) | **83.26%** (`3,685`) | +4.85 pp | +5.83% | [+3.41, +6.30 pp] | `z = 6.5664`, `p < 0.0001` | Higher repeat frequency among buyers, subject to post-treatment selection |

### 5.3 Statistical Significance vs Business Significance

Although the **+14.85%** lift in night orders per assigned user is highly **statistically significant** (`t = 6.3914`, `p < 0.0001`), the standardized effect size is modest (`Cohen's d = 0.0623`) and its **business significance is strongly negative**:
- At `₹475.54` AOV, a single incremental order generates roughly `₹104` in gross margin (`22%`), but after `₹58` rider payout and `₹7` packaging (and promos), each fee-waived order yields only **~₹37.26** variable CM (`₹5,86,968.58 / 15,754`), whereas a fee-paying control order earns **~₹61.98** variable CM (`₹8,42,317.99 / 13,589`).
- Because total conversion barely moved (`+0.35 pp`, `p = 0.3773`), Zippto subsidized existing high-frequency buyers' `₹25` delivery fees and **forfeited ₹2,55,349.41 in night variable margin** (`−₹12.48/assigned user × 21,098`, normalized against control).

### 5.4 Weekly Treatment Effects (Weeks 9–16): Novelty Decay Analysis

| Week | Dates (IST) | `free_delivery` Orders/User | `control` Orders/User | Relative Lift % | `free_delivery` Var. Margin/User | `control` Var. Margin/User |
|---|---|---:|---:|---:|---:|---:|
| **W9** | 2026-09-28 → 10-04 | 0.10840 (`2,287`) | 0.07937 (`1,659`) | **+36.57%** | ₹3.97 | ₹4.74 |
| **W10** | 2026-10-05 → 10-11 | 0.10034 (`2,117`) | 0.07889 (`1,649`) | **+27.19%** | ₹3.84 | ₹5.01 |
| **W11** | 2026-10-12 → 10-18 | 0.09536 (`2,012`) | 0.08511 (`1,779`) | **+12.05%** | ₹3.51 | ₹5.26 |
| **W12** | 2026-10-19 → 10-25 | 0.09044 (`1,908`) | 0.07904 (`1,652`) | **+14.42%** | ₹3.37 | ₹4.87 |
| **W13** | 2026-10-26 → 11-01 | 0.08830 (`1,863`) | 0.08014 (`1,675`) | **+10.19%** | ₹3.31 | ₹4.96 |
| **W14** | 2026-11-02 → 11-08 | 0.09167 (`1,934`) | 0.08148 (`1,703`) | **+12.51%** | ₹3.47 | ₹5.10 |
| **W15** | 2026-11-09 → 11-15 | 0.08797 (`1,856`) | 0.08186 (`1,711`) | **+7.47%** | ₹3.22 | ₹5.05 |
| **W16** | 2026-11-16 → 11-22 | 0.08423 (`1,777`) | 0.08425 (`1,761`) | **−0.03%** | ₹3.14 | ₹5.31 |

**Key finding:** The treatment lift decayed steadily from **+36.57% in Week 9** to **−0.03% in Week 16** while control order rates stayed resilient (`0.079` → `0.084`) — confirming a classic **launch novelty effect** rather than durable incremental demand.

### 5.5 City-Level Causal ITT Effects

| City | T / C Assigned | T vs C Orders/User | Abs. Diff [95% CI] | % Lift | p-value | Var. Margin Diff / User |
|---|---:|---:|---|---:|---:|---:|
| **Bengaluru** | 7,255 / 7,119 | 0.7359 vs 0.6646 | +0.0713 [+0.0208, +0.1219] | +10.74% | `0.0057` | **−₹12.85** (`₹28.24` vs `₹41.09`) |
| **Mumbai** | 6,387 / 6,254 | 0.7681 vs 0.6503 | +0.1178 [+0.0636, +0.1720] | +18.12% | `< 0.0001` | **−₹12.26** (`₹28.01` vs `₹40.27`) |
| **Gurugram** | 3,729 / 3,798 | 0.7654 vs 0.6280 | +0.1374 [+0.0665, +0.2083] | +21.88% | `0.0001` | **−₹10.43** (`₹27.93` vs `₹38.35`) |
| **Hyderabad** | 3,727 / 3,731 | 0.7124 vs 0.6449 | +0.0675 [−0.0017, +0.1367] | +10.47% | `0.0558` | **−₹14.23** (`₹26.58` vs `₹40.81`) |

---

## 6. Dashboard Overview & Global Filter Validation

The full-stack analytics web application (`Spring Boot 3.3.5` + `MySQL 8` + `React 18` + `Recharts`) exposes 9 analytical workspaces (`/dashboard`, `/night-vs-day`, `/cities`, `/unit-economics`, `/experiment`, `/customers`, `/data-quality`, `/reports`, `/ai`) plus an executive landing overview (`/`).

### Verified Global Filter Parity (REST API vs Direct MySQL 8 SQL)
All global filters (`City`, `Hour Band`, `Week`, `Experiment Group`, plus `Period`, `Date Range`, `Segment`, `Store`) flow through `SqlFilterBuilder.appendOrderFilters()` and were verified directly against MySQL 8 queries:

| Filter Scenario Tested | API Orders | API Night Orders | API Net GMV | MySQL SQL Agreement |
|---|---:|---:|---:|---|
| Baseline (`POST_LAUNCH`) | 173,726 | 29,343 | ₹9,51,21,024.41 | Exact match (`cmPerOrd = ₹77.13`) |
| **City = `Bengaluru`** (`POST_LAUNCH`) | 58,749 | 10,070 | ₹3,21,23,771.74 | Exact match (`Night CM/Ord = −₹1.77`) |
| **Hour Band = `00:00-01:00`** (`POST_LAUNCH`) | 12,281 | 12,281 | ₹56,77,845.66 | Exact match (`CM/Ord = +₹6.90`) |
| **Week = `9`** (`2026-09-28 → 10-04`) | 21,954 | 3,946 | ₹1,20,03,773.61 | Exact match (`cmPerOrd = ₹76.66`) |
| **Experiment Group = `free_delivery`** (`POST_LAUNCH`) | 88,625 | 15,754 | ₹4,85,45,364.50 | Exact match (`cmPerOrd = ₹74.26`) |
| **Combined Drill** (`Bengaluru + W9 + 00:00-01:00`) | 606 | 606 | Verified paginated `/api/orders` | Exact match |

---

## 7. CFO Decision Summary

- **Verdict:** **RESTRUCTURE & REPRICE — Do NOT discontinue Night Owl outright; immediately end unconditional `₹0` night delivery.**
- **Supporting Financial Logic:** Cutting `03:00–04:00 IST` (saving `₹5,15,200` allocated fixed burn and stopping `−₹124.64/order` losses), halting unconditional fee waivers (`+₹2.55 L` variable margin recovered), and consolidating Hyderabad & Gurugram dark stores turns Night Owl toward break-even while preserving profitable `00:00–01:00 IST` demand (`+₹6.90/order`) and `85.72%` repeat buyers.
- *(Full executive summary available in standalone one-page [CFO Decision Memo](cfo_memo.md) / `cfo_memo.pdf`.)*

---

## 8. AI Judgment and Validation

### 8.1 Where AI Assisted (Observed Project Evidence)
Based strictly on the project's codebase and session development logs (`transcript.jsonl`), AI assistance was used across four engineering & analytical workflows:
1. **SQL & Schema Engineering:** Drafting normalized relational DDL (`database/schema.sql`, `indexes.sql`) and the 12 analytical queries in `database/analytical_queries.sql` (CTEs for `cost_sheet.json` unit economics, parent-order refund joins, and ITT denominators).
2. **Backend Service & Data Ingestion Logic:** Implementing `DatasetImportService` (staged CSV/JSON validation, UTC→IST normalization, city spelling canonicalization, duplicate removal) alongside `OrderAnalyticsService`, `ExperimentAnalysisService`, `ReportExportService`, and `AiAnalyticsService`.
3. **Statistical Analysis & Documentation:** Implementing Apache Commons Math Welch t-tests, two-proportion z-tests, and chi-square SRM checks, plus structuring analytical reports (`reports/business_analysis.md`, `reports/cfo_memo.md`).
4. **Frontend Visualization & UI Engineering:** Building the React/Recharts analytics views, global filter strip, and dark/light CSS architecture.

### 8.2 Verification Protocol
Every AI-generated query, service method, and numerical claim was independently verified before acceptance:
- **SQL Cross-Verification:** Each query in `database/analytical_queries.sql` and filter combination was executed directly in MySQL 8 (`mysql.exe`) against `zippto_night_owl` and checked for 1:1 numerical parity with REST API outputs and CSV exports.
- **Automated Unit & Integration Testing:** Validated normalization, filter predicates, and Welch t-test / SRM math via JUnit 5 (`mvn clean test`: `DataCleaningRulesTest`, `AnalyticsFilterTest`, `ExperimentStatisticsTest`) plus PowerShell API smoke checks (`Invoke-RestMethod`).
- **Independent Statistical Check:** Verified the Night AOV comparison directly from MySQL raw sums (`SUM(gmv)`, `STDDEV_SAMP(gmv)`) and Python `math.erfc` (`t = 0.3756`, `p = 0.7072`, 95% CI `[−₹4.19, +₹6.18]`).

### 8.3 Documented AI Mistakes & How They Were Caught
During backend verification (`transcript.jsonl`, Steps 270–289), live API smoke testing uncovered **two real AI-introduced defects**:
1. **MySQL `TINYINT(1)` Boolean Parsing Defect (`OrderAnalyticsService.toLong()` & `ExperimentAnalysisService.toLong()`):**
   - *AI mistake:* The generated helper assumed `JdbcTemplate.queryForList()` returned MySQL `TINYINT(1)` flags (`is_night`, `is_post_launch`, `is_on_time`) as `java.lang.Number` instances and fell back to `Long.parseLong(v.toString())`. However, MySQL Connector/J maps `TINYINT(1)` bit columns to `java.lang.Boolean` (`true`/`false`).
   - *Actual incorrect output:* Calling `/api/dashboard/business-questions`, `/api/dashboard/overview?period=POST_LAUNCH`, `/api/ai/ask`, and `/api/reports/export/csv` failed with HTTP `400 BAD_REQUEST` and JSON error `{"status":400,"error":"BAD_REQUEST","message":"For input string: \"true\""}`.
   - *Detection & fix:* Caught immediately by automated API endpoint verification after compilation. Fixed `toLong()` in both services to explicitly check `v instanceof Boolean` and `"true"`/`"false"` strings before numeric parsing, rebuilt, and re-verified HTTP `200` outputs against direct SQL.
2. **Intent-Routing Keyword Precedence Bug (`AiAnalyticsService`):**
   - *AI mistake:* Broad keyword matching checked `q.contains("delivery")` for on-time SLA *before* checking financial profitability.
   - *Actual incorrect output:* Asking `"Is night delivery profitable?"` misrouted to intent `DELIVERY_SLA` (returning on-time % metrics) instead of unit profitability (`−₹21.52/order`).
   - *Detection & fix:* Caught by running the 6 mandatory business question probes against `POST /api/ai/ask`; replaced generic `"delivery"` with `"delivery time"` / `"delivery performance"` and re-tested all 6 probes cleanly.

### 8.4 Decisions Made Using Independently Verified Data
All business recommendations rely strictly on SQL- and test-verified results rather than unverified summaries:
- Rejecting a blanket Night Owl shutdown because MySQL `hour_band` SQL independently proved `00:00–01:00 IST` already generates `+₹84,757.61` (`+₹6.90/order`).
- Rejecting rollout of unconditional `₹0` free delivery despite `+14.85%` order lift because ITT Welch t-tests proved `−₹12.48/user` variable margin destruction (`p < 0.0001`), zero AOV lift (`p = 0.7072`), and full decay to `−0.03%` by Week 16.

---

## 9. Limitations & Risks

1. **8-Week Observation Horizon:** Weeks 9–16 capture short-to-medium-term adoption; longer-term customer lifetime value (LTV) and post-subsidy churn beyond 8 weeks remain unobserved.
2. **Shared Store Fixed-Cost Spillover:** Treatment and control customers order from the same 16 dark stores, preventing arm-specific attribution of `₹2,300/store-night` fixed overhead without shared pro-rata assumptions.
3. **Minor Baseline Activity Difference:** While pre-launch orders/user (`p = 0.8257`) and GMV/user (`p = 0.5337`) were balanced, pre-launch active buyer share differed by `+1.05 pp` (`86.82%` vs `85.77%`, `p = 0.0017`).
4. **Unobserved Operational Drivers:** Dataset omits SKU-level gross margin variance (uses flat `22%` from `cost_sheet.json`), rider shift rejection logs, competitor pricing changes, and refund reason codes (`stockout` vs `quality` vs `late`).
5. **No Automatic Browser DevTools Attachment:** Automated headless browser rendering checks could not attach (`DevToolsActivePort` inactive), so responsive/live DOM visual parity relied on Vite CSS verification (`npm run build`) and direct user visual review.
