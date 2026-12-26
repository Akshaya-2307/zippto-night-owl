-- ============================================================================
-- Zippto Night Owl Analytics - Non-Destructive 500 MB Compression Migration
-- ============================================================================
-- Run AFTER taking a mysqldump backup:
--   mysqldump -h <HOST> -P <PORT> -u <USER> -p --single-transaction zippto_night_owl > backup.sql
--
-- Safety guarantees:
--   * Never drops or truncates any table.
--   * Preserves all rows, columns, foreign keys, and analytical queries.
--   * Converts smallest tables first (refunds -> experiment_assignments -> customers -> orders)
--     to free disk space incrementally before rebuilding orders.
-- ============================================================================

USE zippto_night_owl;

-- 1. Verify MySQL version and InnoDB file-per-table compression support
SELECT VERSION() AS mysql_version,
       @@innodb_file_per_table AS file_per_table,
       @@innodb_strict_mode AS strict_mode,
       @@innodb_page_size AS page_size;

-- 2. Reclaim binary log space first if permitted (ignore if user lacks BINLOG ADMIN)
-- PURGE BINARY LOGS BEFORE NOW();

-- 3. Drop redundant low-cardinality/overlapping composite indexes on orders (metadata-only)
DROP PROCEDURE IF EXISTS zippto_drop_index_if_exists;
DELIMITER $$
CREATE PROCEDURE zippto_drop_index_if_exists(IN p_table VARCHAR(64), IN p_index VARCHAR(64))
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = p_table
          AND index_name = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE ', p_table, ' DROP INDEX ', p_index);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

CALL zippto_drop_index_if_exists('orders', 'idx_orders_hourband_status');
CALL zippto_drop_index_if_exists('orders', 'idx_orders_week_post_status_night');
CALL zippto_drop_index_if_exists('orders', 'idx_orders_hour_post_status');
CALL zippto_drop_index_if_exists('orders', 'idx_orders_city_post_status_night');
CALL zippto_drop_index_if_exists('orders', 'idx_orders_status_date');
DROP PROCEDURE IF EXISTS zippto_drop_index_if_exists;

-- 4. Convert non-empty tables incrementally (smallest first) to ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4
ALTER TABLE refunds                ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4;
ALTER TABLE experiment_assignments ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4;
ALTER TABLE customers              ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4;
ALTER TABLE orders                 ROW_FORMAT=COMPRESSED KEY_BLOCK_SIZE=4;

-- 5. Refresh statistics and verify final sizes & row counts
ANALYZE TABLE orders, customers, experiment_assignments, refunds;

SELECT TABLE_NAME,
       ROW_FORMAT,
       ROUND(DATA_LENGTH / 1048576, 2) AS data_mb,
       ROUND(INDEX_LENGTH / 1048576, 2) AS index_mb,
       ROUND((DATA_LENGTH + INDEX_LENGTH) / 1048576, 2) AS logical_mb
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
ORDER BY (DATA_LENGTH + INDEX_LENGTH) DESC;

SELECT NAME, ROUND(FILE_SIZE / 1048576, 2) AS physical_ibd_mb
FROM information_schema.INNODB_TABLESPACES
WHERE NAME LIKE CONCAT(DATABASE(), '/%')
ORDER BY FILE_SIZE DESC;

SELECT COUNT(*) AS total_orders,
       SUM(status = 'DELIVERED') AS delivered_orders,
       SUM(status = 'CANCELLED') AS cancelled_orders
FROM orders;
