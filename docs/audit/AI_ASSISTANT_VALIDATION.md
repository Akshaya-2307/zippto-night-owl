# AI Analytics Assistant Validation Report

**Implementation:** `zippto-analytics/backend/src/main/java/com/zippto/analytics/service/AiAnalyticsService.java` (`POST /api/ai/ask`)  
**Architecture:** Deterministic SQL-backed analytical routing (`grounded = true`), transparent API provenance (`dataSources`), key metrics badges (`supportingMetrics`), and explicit hallucination prevention (`LIMITATION` handler for missing fields such as SKU, weather, NPS, competitor prices).

---

## 1. Phase-9 Evaluation Test Matrix (Before vs After Fix)

| # | Test Question | Before Audit (`intent` & Verdict) | After Fix (`intent` & Live MySQL Output) | Numerical Agreement | Status |
|---:|---|---|---|---|---|
| **1** | `"Which city has the worst night contribution margin?"` | `CITY_PROFITABILITY` (PASS) | `CITY_PROFITABILITY` → Hyderabad `−₹52.14/ord` (`−₹2,63,896.17`), Gurugram `−₹50.65`, Mumbai `−₹9.41`, Bengaluru `−₹1.77` | Exact SQL match | **PASS** |
| **2** | `"Is free delivery financially sustainable?"` | `EXPERIMENT_ANALYSIS` *(partial, didn't state sustainability verdict or AOV p-value)* | `EXPERIMENT_ANALYSIS` → **"No — unconditional free night delivery is NOT financially sustainable"** (`+14.85%` orders, AOV `+0.21%` `p=0.7072`, Var CM `−₹12.48/user`, `−30.96%`) | Exact ITT match | **PASS** |
| **3** | `"Does night delivery increase order frequency?"` | `EXECUTIVE_SNAPSHOT` *(FAIL: generic fallback)* | `ORDER_FREQUENCY_ANALYSIS` → Separates **causal ITT** (`4.2006` vs `4.0714` = `+3.17%`, `+0.1292 ord/user`, `p=0.0001`; no day cannibalization) from **observational cohorts** (`Both 7.26` vs `Day Only 3.97`) | Exact SQL & Welch t-test match | **PASS** |
| **4** | `"Which customer segment contributes the most margin?"` | `PROFITABILITY_SUMMARY` *(FAIL: compared Day vs Night instead of customer segments)* | `CUSTOMER_SEGMENT_MARGIN` → **`Day Only`: `₹1,10,36,060.49`** (`₹385.71/user`), **`Both Night & Day`: `₹42,32,005.81`** (**`₹546.77/user`**), **`Night Only`: `₹1,91,534.04`** (`₹155.97/user`) | Exact SQL match | **PASS** |
| **5** | `"What are the largest cost drivers?"` | `EXECUTIVE_SNAPSHOT` *(FAIL: generic fallback)* | `COST_DRIVERS` → Night costs (`₹39,68,095.00`): **#1 Store Fixed `₹20,60,800` (`51.9%`)**, **#2 Riders `₹17,01,894` (`42.9%`)**, **#3 Packaging `₹2,05,401` (`5.2%`)**; Combined Riders `₹67,28,164` | Exact SQL match | **PASS** |
| **6** | `"Which city should receive additional investment?"` | `EXECUTIVE_SNAPSHOT` *(FAIL: generic fallback)* | `CITY_INVESTMENT_PRIORITY` → **Primary: Bengaluru** (`10,070` night orders, `−₹1.77/ord`), **Secondary: Mumbai** (`−₹9.41/ord`); rejects expansion in Gurugram/Hyderabad | Exact SQL match | **PASS** |
| **7** | `"What is the break-even order volume?"` | `EXECUTIVE_SNAPSHOT` *(FAIL: generic fallback)* | `BREAK_EVEN_ANALYSIS` → **`42,308` orders (`+44.2%` above `29,343`)**, break-even fee **`₹33.10/ord`** at current volume; city gaps (`Bengaluru +361`, `Mumbai +1,758`, `Gurugram +5,565`, `Hyderabad +5,315`) | Exact arithmetic match (`Fixed / VarCM`) | **PASS** |
| **8** | `"What are the major limitations of the experiment?"` | `EXPERIMENT_ANALYSIS` *(partial, omitted limitations & novelty decay)* | `EXPERIMENT_LIMITATIONS` → **W9→W16 decay (`36.57% → −0.03%`)**, pre-treatment active share diff (`+1.05 pp, p=0.0017`), SRM (`p=0.3389`), shared store fixed spillover, user clustering & missing external data | Exact SQL & z-test match | **PASS** |

---

## 2. Automated Test Coverage

- Added [AiAnalyticsServiceTest.java](../../backend/src/test/java/com/zippto/analytics/service/AiAnalyticsServiceTest.java), testing all 8 evaluation prompts end-to-end against deterministic service contracts to guarantee zero regression in keyword routing and `grounded = true` enforcement.
- Verified all 8 live responses against MySQL `8.0` on port `8086` after final build.
