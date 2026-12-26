# Zippto Night Owl – Data Quality Report

**Dataset:** `zippto_night_owl_v1.1.zip`
**Period:** 16 weeks (`2026-08-03 06:00:31` IST to `2026-11-22 23:59:33` IST for delivered orders; refund timestamps extend to `2026-11-23 05:03:47` IST)
**Launch boundary:** `2026-09-28 00:00:00` IST (Week 9)

## Reconciliation Waterfall
| Stage | Count | Notes |
|---|---:|---|
| Raw rows in `orders.csv` | **340,249** | Includes delivered, cancelled, refund negative rows, duplicates, and test rows |
| Duplicate `order_id` rows removed | **−3,702** | 1,133 exact full-row duplicates + 2,569 differing by city spelling (`1,022`), UTC/IST format (`775`), or both (`772`). Zero discrepancies remain after normalization |
| Unique `order_id` rows | **336,547** | 317,851 `DELIVERED`, 10,005 `REFUNDED`, 8,691 `CANCELLED` |
| Test rows removed (`is_test = True`, `C_TEST_QA`) | **−900** | 870 `DELIVERED`, 30 `CANCELLED` (917 raw test rows including 17 duplicates) |
| Refund negative rows moved to `refunds` table | **−10,005** | 100% end in `-R`, 100% negative GMV, 100% link 1:1 to a valid delivered non-test order |
| Cancelled orders kept for audit only | **−8,661** | Excluded from delivered business metrics |
| **Final cleaned `DELIVERED` orders** | **316,981** | 143,255 pre-launch (Weeks 1–8) + 173,726 post-launch (Weeks 9–16: **29,343 night** + **144,383 day**) |

## Cleaning Rules Applied
1. **City normalization:** Trimmed whitespace, lowercased, and mapped 13 raw variants (`BLR`, `Bangalore`, `bengaluru `, `Bombay`, `mumbai`, `Gurgaon`, `gurugram`, `Hyd`, `hyderabad `) to canonical `Bengaluru`, `Mumbai`, `Gurugram`, `Hyderabad`. Zero mismatches remain against `stores.csv`, `customers.csv`, or `riders.csv`.
2. **UTC → IST normalization:** Detected **102,224** raw rows stamped in UTC (`source_system = 'legacy_pos'`, ISO-8601 `...Z`). Added `+05:30` IST offset before extracting `operating_date`, `order_hour`, `week_number`, `is_night`, and `is_post_launch`. Without conversion, **12,164** post-launch delivered `legacy_pos` orders are misclassified between night and day.
3. **Deduplication after normalization:** Deduplicated by `order_id` (retaining the canonical `app`/IST representation when paired with `legacy_pos`/UTC). Removed **3,702** duplicate rows.
4. **Test order removal:** Filtered `is_test = true` (all linked to `C_TEST_QA`), removing 917 raw rows (900 unique). Zero orphan FKs remain.
5. **Refund attribution:** Normalized negative `REFUNDED` rows (`-R` suffix stripped) into `refunds.refund_amount` (positive INR). Because **4,303** refunds cross the night/day boundary and **33** cross the `2026-09-28` launch boundary relative to their parent order's timestamp, all refund metrics join `refunds.order_id = orders.order_id` and inherit the **parent order's** city, date, and night/day classification.
6. **Missing values:** Blank `promo_code` and `delivered_minutes` (on cancelled/refunded rows only) stored as SQL `NULL`. Zero missing `delivered_minutes` on delivered orders.
7. **Store-night cost completeness:** Seeded all `16 night-enabled stores × 56 post-launch nights = 896` rows in `store_night_costs` (INR 2,300/store-night = INR 2,060,800 total). Observed minimum orders per store-night is 10 (maximum 66), so 0 store-nights were empty in this dataset, yet `LEFT JOIN` ensures any future 0-order store-nights are still charged.
