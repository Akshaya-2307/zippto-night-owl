# Database Design – Zippto Night Owl Analytics (MySQL 8.0)

Normalized relational schema stored in `database/schema.sql` with performance indexes in `database/indexes.sql`.

## Tables (12)
1. `customers` (`customer_id` PK) — 42,000 customers across 4 cities.
2. `stores` (`store_id` PK) — 28 stores (16 `night_enabled = 1`, 12 day-only).
3. `riders` (`rider_id` PK) — 240 riders (60 per city).
4. `promotions` (`promo_code` PK) — `SAVE15` (day) & `NIGHT15` (night).
5. `experiment_assignments` (`customer_id` PK/FK) — `free_delivery` (21,098) & `control` (20,902).
6. `rider_costs` (`hour` PK) — Hourly rider payout (`₹58` 0–3h, `₹42` 4–5/22–23h, `₹34` 6–21h).
7. `packaging_costs` (`config_key` PK) — `cost_sheet.json` parameters (`0.22`, `₹7`, `₹2,300`).
8. `orders` (`order_id` PK) — 325,642 cleaned non-test orders (316,981 `DELIVERED` + 8,661 `CANCELLED`), stored with canonical city, IST timestamp, original UTC flag, `is_night`, `is_post_launch`, `hour_band`, `week_number`, and `is_on_time`.
9. `refunds` (`refund_id` PK, `order_id` UNIQUE FK) — 10,005 positive-magnitude refund rows linked 1:1 to parent delivered orders.
10. `store_night_costs` (`store_id, operating_date` PK) — Full calendar grid (`16 × 56 = 896` rows) guaranteeing zero-order store-nights are always charged.
11. `import_runs` (`run_id` PK) — Tracks dataset import executions and reconciliation metrics.
12. `data_quality_logs` (`id` PK) — Auditable cleaning events with JSON detail payloads.
