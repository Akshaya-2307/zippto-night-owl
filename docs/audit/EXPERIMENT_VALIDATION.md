# Randomized Free-Delivery Experiment Statistical Validation

**Experiment:** Post-Launch Night Delivery Fee Waiver (`free_delivery = ₹0` vs `control = ₹25`) across `N = 42,000` assigned users over Weeks 9–16 (`2026-09-28` to `2026-11-22` IST).  
**Verification Method:** Independently reconstructed from `experiment_assignment.csv`, `customers.csv`, `orders.csv`, `cost_sheet.json`, and `cost_rider_by_hour.csv` in Python and reconciled against `ExperimentAnalysisService.java` (`/api/experiment/*`).

---

## 1. Experiment Design, Integrity & Exposure Audit

- **Assignment Population:** `21,098` `free_delivery` (`50.23%`) vs `20,902` `control` (`49.77%`), `0` missing customer records, `0` unassigned post-launch night orders.
- **Exposure Contamination Check:** `0` control night orders charged `₹0` delivery fee; `0` treatment night orders charged `> ₹0`. **100% protocol adherence** on delivery fees.
- **Sample Ratio Mismatch (50/50 Chi-Square):** `χ² = 0.9147` (`df = 1`, **`p = 0.3389`**) → **No SRM detected.**
- **City-Level Stratification Balance:** `χ² = 2.4062` (`df = 3`, **`p = 0.4925`**) across Bengaluru (`50.47%`), Mumbai (`50.53%`), Gurugram (`49.54%`), Hyderabad (`49.97%`).
- **Pre-Treatment Balance (Weeks 1–8 Pre-Launch):**
  - Pre-Launch Orders / Assigned User: `3.4076` vs `3.4141` (`diff = −0.0065`, Welch `t = −0.2202`, `p = 0.8257`) → **Balanced.**
  - Pre-Launch GMV / Assigned User: `₹1,961.78` vs `₹1,972.91` (`diff = −₹11.13`, `t = −0.6223`, `p = 0.5337`) → **Balanced.**
  - Pre-Launch Active Share: `86.82%` vs `85.77%` (`diff = +1.05 pp`, `z = 3.1338`, **`p = 0.0017`**) → **Flagged Baseline Imbalance:** slight baseline propensity gap (`+1.05 pp` active rate), though order frequency and GMV are balanced.

---

## 2. Causal Intention-to-Treat (ITT) Effects vs Descriptive Comparisons

> **Methodological Separation:** Primary causal metrics divide by **all assigned users (`21,098` vs `20,902`)**, preserving randomization. Conditional metrics (`Night AOV`, `Repeat Among Night Buyers`) condition on post-treatment ordering and are explicitly tagged as **descriptive/conditional** alongside user-clustered standard errors.

### A. Causal ITT Estimates (All Assigned Users in Denominator)

| Metric | `free_delivery` (`N=21,098`) | `control` (`N=20,902`) | Abs. Effect | Relative Lift | 95% CI | Test & p-value |
|---|---:|---:|---:|---:|---|---|
| **Night Orders / Assigned User** | **0.746706** (`15,754`) | **0.650129** (`13,589`) | **+0.096577** | **+14.85%** | `[+0.06696, +0.12619]` | Welch `t = 6.3914`, `p < 0.0001` |
| **Total Post Orders / Assigned User** | **4.2006** (`88,625`) | **4.0714** (`85,101`) | **+0.1292** | **+3.17%** | `[+0.0635, +0.1949]` | Welch `t = 3.8559`, `p = 0.0001` |
| **Day Post Orders / Assigned User** | 3.4539 (`72,871`) | 3.4213 (`71,512`) | +0.0326 | +0.95% | — | Welch `t = 1.0912`, `p = 0.2752` (no cannibalization) |
| **Night Conversion Rate (`≥1` night)** | 21.53% (`4,542`) | 21.18% (`4,426`) | +0.35 pp | +1.67% | `[−0.43, +1.14 pp]` | `z = 0.8829`, `p = 0.3773` (NS) |
| **Night Repeat Rate (All Assigned, `≥2`)** | 18.97% (`4,002`) | 17.63% (`3,685`) | +1.34 pp | +7.59% | `[+0.60, +2.08 pp]` | `z = 3.5475`, `p = 0.0004` |
| **Night Net Revenue / Assigned User** | ₹76.36 | ₹82.56 | **−₹6.20** | −7.51% | — | Welch `t = −3.5026`, `p = 0.0005` |
| **Night Variable CM / Assigned User** | **₹27.82** | **₹40.30** | **−₹12.48** | **−30.96%** | **`[−₹14.16, −₹10.80]`** | Welch `t = −14.5740`, `p < 0.0001` |
| **Night Fully-Loaded CM / User** *(incl. ₹49.07 pro-rata fixed)* | **−₹21.25** | **−₹8.77** | **−₹12.48** | — | `[−₹14.16, −₹10.80]` | `p < 0.0001` |
| **Total Variable CM / Assigned User** | ₹364.37 | ₹371.84 | **−₹7.47** | −2.01% | `[−₹13.77, −₹1.16]` | Welch `t = −2.3199`, `p = 0.0204` |

### B. Conditional / Descriptive Comparisons & Clustering Audit (Added in `ExperimentAnalysisService`)

| Conditional Metric | `free_delivery` | `control` | Diff | Test & Standard Error | p-value | 95% CI |
|---|---:|---:|---:|---|---|---|
| **Night AOV (Order-Level Welch)** | ₹475.54 (`15,754`) | ₹474.54 (`13,589`) | +₹0.99 (`+0.21%`) | Welch `t = 0.3756` | `0.7072` | `[−₹4.19, +₹6.18]` |
| **Night AOV (User-Clustered Delta Method)** | ₹475.54 (`SE=1.8177`) | ₹474.54 (`SE=1.9323`) | +₹0.99 | Clustered `SE_diff = 2.6529` (`z=0.374`) | `0.7081` | `[−₹4.21, +₹6.19]` |
| **Night Repeat Rate Among Night Buyers** | 88.11% (`4,002/4,542`) | 83.26% (`3,685/4,426`) | +4.85 pp | `z = 6.5664` (subject to selection) | `< 0.0001` | `[+3.41, +6.30 pp]` |

---

## 3. Weekly Novelty Decay & City Heterogeneity

### Weekly Lift Trajectory (`free_delivery` vs `control`, Weeks 9–16)
- **W9 (`+36.57%`, `p < 0.0001`) → W10 (`+27.19%`, `p < 0.0001`) → W11 (`+12.05%`, `p=0.0023`) → W12 (`+14.42%`, `p=0.0004`) → W13 (`+10.19%`, `p=0.0112`) → W14 (`+12.51%`, `p=0.0017`) → W15 (`+7.47%`, `p=0.0620`) → W16 (`−0.03%`, `p = 0.9940`).**
- Treatment frequency declined steadily over 8 weeks back to parity with control (`0.08423` vs `0.08425`), demonstrating **novelty decay** rather than durable habit formation from the ₹25 subsidy.

### City-Level Causal ITT Effects
- **Bengaluru:** `+10.74%` orders/user (`p = 0.0057`), **`−₹12.85/user` margin loss**.
- **Mumbai:** `+18.12%` orders/user (`p < 0.0001`), **`−₹12.26/user` margin loss**.
- **Gurugram:** `+21.88%` orders/user (`p = 0.0001`), **`−₹10.43/user` margin loss**.
- **Hyderabad:** `+10.47%` orders/user (`p = 0.0558`), **`−₹14.23/user` margin loss**.

---

## 4. Statistical vs Commercial Significance

1. **Statistical Significance Achieved on Volume (`p < 0.0001`):** Waiving the ₹25 fee caused `+2,165` gross incremental treatment orders (`0.096577 × 21,098`, adjusted across arms).
2. **Commercial Failure (`−₹12.48/assigned user`, `−₹2.55 L` foregone margin):** Waiving ₹25/order while earning `22%` gross margin on `₹475` baskets without increasing AOV (`p=0.7072`) or new-buyer conversion (`p=0.3773`) destroyed `30.96%` of variable margin per assigned user and failed to persist past Week 15. **Recommendation: Reject unconditional free delivery.**
