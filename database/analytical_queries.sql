-- ============================================================================
-- Zippto Night Owl Analytics - Reference SQL Queries for All 12 Business Questions
-- ============================================================================
-- Every query uses cleaned, delivered orders unless explicitly specified.
-- Refunds are joined by parent order_id so refund attribution always matches
-- the original order's IST date, hour, city, and night/day classification.
-- ============================================================================
USE zippto_night_owl;

-- Q1: Total delivered orders after cleaning across all 16 weeks
SELECT COUNT(*) AS total_delivered_orders
FROM orders
WHERE status = 'DELIVERED';

-- Q2: Net GMV (GMV - Refunds) by city since launch, ranked highest to lowest
SELECT
    o.city,
    COUNT(*) AS orders,
    ROUND(SUM(o.gmv), 2) AS gross_gmv,
    ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunds,
    ROUND(SUM(o.gmv) - COALESCE(SUM(r.refund_amount), 0), 2) AS net_gmv
FROM orders o
LEFT JOIN refunds r ON r.order_id = o.order_id
WHERE o.status = 'DELIVERED'
  AND o.is_post_launch = 1
GROUP BY o.city
ORDER BY net_gmv DESC;

-- Q3: Share of orders since launch that are night orders (%)
SELECT
    SUM(CASE WHEN is_night = 1 THEN 1 ELSE 0 END) AS night_orders,
    COUNT(*) AS total_post_launch_orders,
    ROUND(100.0 * SUM(CASE WHEN is_night = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS night_order_share_pct
FROM orders
WHERE status = 'DELIVERED'
  AND is_post_launch = 1;

-- Q4: Average Order Value (GMV) for night and day orders since launch
SELECT
    CASE WHEN is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
    COUNT(*) AS orders,
    ROUND(SUM(gmv), 2) AS total_gmv,
    ROUND(AVG(gmv), 2) AS aov
FROM orders
WHERE status = 'DELIVERED'
  AND is_post_launch = 1
GROUP BY is_night;

-- Q5: On-time delivery % (delivered_minutes <= promised_minutes) for night and day since launch
SELECT
    CASE WHEN is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
    COUNT(*) AS orders,
    SUM(CASE WHEN is_on_time = 1 THEN 1 ELSE 0 END) AS on_time_orders,
    ROUND(100.0 * SUM(CASE WHEN is_on_time = 1 THEN 1 ELSE 0 END) / COUNT(*), 2) AS on_time_pct
FROM orders
WHERE status = 'DELIVERED'
  AND is_post_launch = 1
GROUP BY is_night;

-- Q6: Contribution margin per order for night and day since launch
--     Includes ALL store-nights in store_night_costs (even 0-order store-nights).
WITH cfg AS (
    SELECT gross_margin_on_goods, packaging_cost_per_order
    FROM packaging_costs
    WHERE config_key = 'default'
),
order_pnl AS (
    SELECT
        o.is_night,
        COUNT(*) AS order_count,
        SUM(o.gmv) AS gmv,
        SUM(o.discount) AS discounts,
        SUM(o.delivery_fee) AS delivery_fees,
        SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee) AS net_revenue,
        SUM(rc.rider_cost_per_order) AS rider_cost,
        SUM(cfg.packaging_cost_per_order) AS packaging_cost
    FROM orders o
    CROSS JOIN cfg
    JOIN rider_costs rc ON rc.hour = o.order_hour
    WHERE o.status = 'DELIVERED'
      AND o.is_post_launch = 1
    GROUP BY o.is_night
),
night_fixed AS (
    SELECT COALESCE(SUM(night_cost_inr), 0) AS total_store_night_cost
    FROM store_night_costs
)
SELECT
    CASE WHEN p.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
    p.order_count,
    ROUND(p.gmv, 2) AS gmv,
    ROUND(p.discounts, 2) AS discounts,
    ROUND(p.delivery_fees, 2) AS delivery_fees,
    ROUND(p.net_revenue, 2) AS net_revenue,
    ROUND(p.rider_cost, 2) AS rider_cost,
    ROUND(p.packaging_cost, 2) AS packaging_cost,
    ROUND(CASE WHEN p.is_night = 1 THEN nf.total_store_night_cost ELSE 0 END, 2) AS store_night_cost,
    ROUND(
        p.net_revenue - p.rider_cost - p.packaging_cost
        - CASE WHEN p.is_night = 1 THEN nf.total_store_night_cost ELSE 0 END, 2
    ) AS contribution_margin,
    ROUND(
        (p.net_revenue - p.rider_cost - p.packaging_cost
        - CASE WHEN p.is_night = 1 THEN nf.total_store_night_cost ELSE 0 END) / p.order_count, 2
    ) AS margin_per_order
FROM order_pnl p
CROSS JOIN night_fixed nf;

-- Q7: City with the most negative contribution margin per night order (since launch)
WITH cfg AS (
    SELECT gross_margin_on_goods, packaging_cost_per_order
    FROM packaging_costs
    WHERE config_key = 'default'
),
city_orders AS (
    SELECT
        o.city,
        COUNT(*) AS night_orders,
        SUM(cfg.gross_margin_on_goods * (o.gmv - o.discount) + o.delivery_fee) AS net_revenue,
        SUM(rc.rider_cost_per_order) AS rider_cost,
        SUM(cfg.packaging_cost_per_order) AS packaging_cost
    FROM orders o
    CROSS JOIN cfg
    JOIN rider_costs rc ON rc.hour = o.order_hour
    WHERE o.status = 'DELIVERED'
      AND o.is_post_launch = 1
      AND o.is_night = 1
    GROUP BY o.city
),
city_fixed AS (
    SELECT city, SUM(night_cost_inr) AS store_night_cost
    FROM store_night_costs
    GROUP BY city
)
SELECT
    co.city,
    co.night_orders,
    ROUND(co.net_revenue - co.rider_cost - co.packaging_cost - cf.store_night_cost, 2) AS night_contribution_margin,
    ROUND((co.net_revenue - co.rider_cost - co.packaging_cost - cf.store_night_cost) / co.night_orders, 2) AS margin_per_night_order
FROM city_orders co
JOIN city_fixed cf ON cf.city = co.city
ORDER BY margin_per_night_order ASC;

-- Q8: Night repeat rate since launch
WITH cust_night AS (
    SELECT customer_id, COUNT(*) AS night_order_cnt
    FROM orders
    WHERE status = 'DELIVERED'
      AND is_post_launch = 1
      AND is_night = 1
    GROUP BY customer_id
)
SELECT
    COUNT(*) AS night_customers,
    SUM(CASE WHEN night_order_cnt >= 2 THEN 1 ELSE 0 END) AS repeat_night_customers,
    ROUND(100.0 * SUM(CASE WHEN night_order_cnt >= 2 THEN 1 ELSE 0 END) / COUNT(*), 2) AS night_repeat_rate_pct
FROM cust_night;

-- Q9: Refund rate (refunded GMV / GMV * 100) for night and day since launch
SELECT
    CASE WHEN o.is_night = 1 THEN 'NIGHT' ELSE 'DAY' END AS segment,
    ROUND(SUM(o.gmv), 2) AS total_gmv,
    ROUND(COALESCE(SUM(r.refund_amount), 0), 2) AS refunded_gmv,
    ROUND(100.0 * COALESCE(SUM(r.refund_amount), 0) / SUM(o.gmv), 2) AS refund_rate_pct
FROM orders o
LEFT JOIN refunds r ON r.order_id = o.order_id
WHERE o.status = 'DELIVERED'
  AND o.is_post_launch = 1
GROUP BY o.is_night;

-- Q10: Duplicate order rows removed (from latest import_runs audit)
SELECT run_id, raw_row_count, duplicate_rows_removed, cleaned_delivered_count
FROM import_runs
ORDER BY started_at DESC
LIMIT 1;

-- Q11: Raw rows with timestamps stamped in UTC (from latest import_runs audit)
SELECT run_id, raw_row_count, utc_raw_row_count
FROM import_runs
ORDER BY started_at DESC
LIMIT 1;

-- Q12: Experiment ITT - night orders per assigned user (denominator = ALL assigned users)
WITH user_night AS (
    SELECT
        ea.experiment_group,
        ea.customer_id,
        COUNT(o.order_id) AS night_orders
    FROM experiment_assignments ea
    LEFT JOIN orders o
      ON o.customer_id = ea.customer_id
     AND o.status = 'DELIVERED'
     AND o.is_post_launch = 1
     AND o.is_night = 1
    GROUP BY ea.experiment_group, ea.customer_id
)
SELECT
    experiment_group,
    COUNT(*) AS assigned_users,
    SUM(night_orders) AS total_night_orders,
    SUM(CASE WHEN night_orders > 0 THEN 1 ELSE 0 END) AS converted_users,
    ROUND(100.0 * SUM(CASE WHEN night_orders > 0 THEN 1 ELSE 0 END) / COUNT(*), 4) AS conversion_rate_pct,
    ROUND(SUM(night_orders) / COUNT(*), 6) AS night_orders_per_assigned_user
FROM user_night
GROUP BY experiment_group;
