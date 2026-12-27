# MySQL 8 Database & Storage Optimization Report

**Schema:** `zippto_night_owl` (`12` relational tables)  
**Production Target Compatibility:** MySQL `8.0` (local / Railway `500 MB` budget) and **TiDB Cloud Starter** (`database/tidb_schema_and_indexes.sql`, TLS `VERIFY_IDENTITY`).

---

## 1. Live Table Storage & Compression Audit (`SHOW TABLE STATUS`)

| Table | Engine & Row Format | Rows | Data Size (Bytes) | Index Size (Bytes) | Total MB |
|---|---|---:|---:|---:|---:|
| `orders` | InnoDB `COMPRESSED (KEY_BLOCK_SIZE=4)` | 322,250* | 24,322,048 | 14,094,336 | **36.64 MB** |
| `customers` | InnoDB `COMPRESSED (KEY_BLOCK_SIZE=4)` | 41,493* | 1,970,176 | 397,312 | **2.26 MB** |
| `experiment_assignments` | InnoDB `COMPRESSED (KEY_BLOCK_SIZE=4)` | 42,024* | 1,183,744 | 397,312 | **1.51 MB** |
| `refunds` | InnoDB `COMPRESSED (KEY_BLOCK_SIZE=4)` | 9,884* | 659,456 | 69,632 | **0.70 MB** |
| `store_night_costs` | InnoDB Dynamic | 896 | 81,920 | 49,152 | **0.13 MB** |
| Remaining 7 dim/audit tables | InnoDB Dynamic | 326 | 114,688 | 49,152 | **0.16 MB** |
| **Total Schema Footprint** | — | — | **28.33 MB** | **15.06 MB** | **41.40 MB** |

*\*InnoDB `SHOW TABLE STATUS` displays approximate row statistics; exact `COUNT(*)` verified: `325,642` cleaned orders (`316,981` DELIVERED + `8,661` CANCELLED), `42,000` customers, `42,000` experiment assignments, `10,005` refunds.*

---

## 2. Index Architecture & `EXPLAIN` Execution Plans

To fit within Railway's strict `500 MB` volume ceiling (including transient transaction log / re-import burst) while keeping analytical queries fast, `database/indexes.sql` preserves high-selectivity composite indexes and intentionally omits ~85 MB of redundant single-column indexes:

### Active Indexes on `orders`
1. `PRIMARY (order_id)`
2. `idx_orders_post_status_night (is_post_launch, status, is_night)`
3. `idx_orders_store_date_night (store_id, operating_date, is_night, status)`
4. `idx_orders_customer_post_night (customer_id, is_post_launch, is_night, status)`
5. Foreign key indexes: `fk_orders_rider`, `fk_orders_promo`

### Observed `EXPLAIN` Plans (MySQL `8.0`)

| Query Pattern | Index Used | Access `type` | `Extra` | Assessment |
|---|---|---|---|---|
| **Q1/Overview Totals + Refunds (`DELIVERED`, `is_post_launch=1`)** | `idx_orders_post_status_night` (`len=83`) + `uq_refunds_order_id` | `ref` + `eq_ref` (`r` = 1 row) | `Using index` on `r` | Fast selective index lookup (`~161k` post-launch rows) |
| **Night vs Day Aggregation** | `idx_orders_post_status_night` | `ref` | `Using index` (covering counts!) | Optimal covering index scan |
| **City Net GMV & Refund Attribution** | `idx_orders_post_status_night` + `uq_refunds_order_id` | `ref` + `eq_ref` | `Using temporary` (4 cities) + `Using index` (`r`) | Minimal 4-row temporary hash |
| **Experiment ITT User-Level Left Join** | `idx_exp_group` (`42,024`) -> `idx_orders_customer_post_night` | `index` -> `ref` (`len=166`) | `Using index; Using temporary` | Covering index lookup per user (`~3` orders/user) |
| **Paginated Orders Explorer (`ORDER BY created_at_ist DESC LIMIT 25`)** | *(none for `created_at_ist`)* | `ALL` (`322,250`) | `Using where; Using filesort` | **Measured latency:** `566.7 ms` avg (`410–767 ms`). Left without an extra index on `(status, created_at_ist)` to preserve tight `500 MB` Railway storage headroom; safe to add on TiDB `5 GB` deployments if desired. |
