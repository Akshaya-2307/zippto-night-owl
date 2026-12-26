-- ============================================================================
-- Zippto Night Owl Analytics - Performance Indexes for ~317k+ orders (MySQL 8)
-- Idempotent script: safe to run on clean or already-indexed databases.
-- ============================================================================
USE zippto_night_owl;

DROP PROCEDURE IF EXISTS zippto_create_index;

DELIMITER $$
CREATE PROCEDURE zippto_create_index(
    IN p_table VARCHAR(64),
    IN p_index VARCHAR(64),
    IN p_cols  VARCHAR(255)
)
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = p_table
          AND index_name = p_index
    ) THEN
        SET @ddl = CONCAT('CREATE INDEX ', p_index, ' ON ', p_table, ' (', p_cols, ')');
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

-- Essential high-value composite indexes on orders (tuned for 500 MB MySQL 8 free-tier budget).
-- Keeping only these 3 composite indexes (plus FK indexes & PRIMARY) shrinks orders.ibd from ~248 MB (Dynamic)
-- to ~68 MB (COMPRESSED KEY_BLOCK_SIZE=8) while still serving all 12 analytical queries & ITT joins cleanly.
CALL zippto_create_index('orders', 'idx_orders_post_status_night', 'is_post_launch, status, is_night');
CALL zippto_create_index('orders', 'idx_orders_store_date_night', 'store_id, operating_date, is_night, status');
CALL zippto_create_index('orders', 'idx_orders_customer_post_night', 'customer_id, is_post_launch, is_night, status');

-- Redundant low-cardinality/overlapping composite indexes (~85 MB bloat uncompressed) intentionally omitted:
--   idx_orders_city_post_status_night, idx_orders_status_date,
--   idx_orders_hour_post_status, idx_orders_week_post_status_night, idx_orders_hourband_status

-- Store-night lookup index
CALL zippto_create_index('store_night_costs', 'idx_snc_city_date', 'city, operating_date');

-- Experiment lookup index
CALL zippto_create_index('experiment_assignments', 'idx_exp_group', 'experiment_group');

-- Dimension city indexes
CALL zippto_create_index('customers', 'idx_customers_city', 'city');
CALL zippto_create_index('stores', 'idx_stores_city_night', 'city, night_enabled');
CALL zippto_create_index('riders', 'idx_riders_city', 'city');

-- Data quality log lookup
CALL zippto_create_index('data_quality_logs', 'idx_dql_run_stage', 'import_run_id, stage');

DROP PROCEDURE IF EXISTS zippto_create_index;
