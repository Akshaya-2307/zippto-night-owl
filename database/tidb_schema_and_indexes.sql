-- ============================================================================
-- Zippto Night Owl Analytics & Business Intelligence Platform
-- TiDB Cloud Starter (MySQL 8 Compatible) Schema & Idempotent Index Script
-- ============================================================================
-- Safe for existing data:
--   * Uses CREATE DATABASE/TABLE/INDEX IF NOT EXISTS (never drops or truncates).
--   * Uses native TiDB idempotent index syntax without stored routines or custom separators.
--   * TiKV automatically handles storage compression under the hood.
-- ============================================================================

CREATE DATABASE IF NOT EXISTS zippto_night_owl
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE zippto_night_owl;

-- 1. Customers dimension (42,000 rows)
CREATE TABLE IF NOT EXISTS customers (
    customer_id VARCHAR(20) NOT NULL,
    city        VARCHAR(32) NOT NULL,
    signup_date DATE        NOT NULL,
    PRIMARY KEY (customer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Stores dimension (28 rows: 7 per city, 4 night-enabled per city)
CREATE TABLE IF NOT EXISTS stores (
    store_id      VARCHAR(20) NOT NULL,
    city          VARCHAR(32) NOT NULL,
    night_enabled TINYINT(1)  NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. Riders dimension (240 rows: 60 per city)
CREATE TABLE IF NOT EXISTS riders (
    rider_id VARCHAR(20) NOT NULL,
    city     VARCHAR(32) NOT NULL,
    PRIMARY KEY (rider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Promotions dimension (SAVE15, NIGHT15)
CREATE TABLE IF NOT EXISTS promotions (
    promo_code       VARCHAR(32)   NOT NULL,
    description      VARCHAR(200)  NOT NULL,
    discount_pct     DECIMAL(5,2)  NOT NULL,
    max_discount_inr DECIMAL(10,2) NOT NULL,
    applies_to       VARCHAR(16)   NOT NULL,
    PRIMARY KEY (promo_code),
    CONSTRAINT chk_promo_applies_to CHECK (applies_to IN ('DAY', 'NIGHT', 'ALL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. Experiment assignments (42,000 rows, 1:1 with customers)
CREATE TABLE IF NOT EXISTS experiment_assignments (
    customer_id      VARCHAR(20) NOT NULL,
    experiment_group VARCHAR(24) NOT NULL,
    assigned_at      DATE        NOT NULL,
    PRIMARY KEY (customer_id),
    CONSTRAINT fk_exp_customer FOREIGN KEY (customer_id) REFERENCES customers (customer_id),
    CONSTRAINT chk_exp_group CHECK (experiment_group IN ('free_delivery', 'control'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. Rider cost per order by IST hour (0-23)
CREATE TABLE IF NOT EXISTS rider_costs (
    hour                 TINYINT UNSIGNED NOT NULL,
    rider_cost_per_order DECIMAL(8,2)     NOT NULL,
    PRIMARY KEY (hour),
    CONSTRAINT chk_rider_hour CHECK (hour <= 23)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Packaging / unit-economics cost sheet configuration
CREATE TABLE IF NOT EXISTS packaging_costs (
    config_key               VARCHAR(64)   NOT NULL,
    gross_margin_on_goods    DECIMAL(6,4)  NOT NULL,
    packaging_cost_per_order DECIMAL(8,2)  NOT NULL,
    night_store_cost_inr     DECIMAL(10,2) NOT NULL,
    notes                    VARCHAR(500)  NULL,
    updated_at               DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. Cleaned Orders (DELIVERED and CANCELLED, test rows excluded, deduped, IST)
CREATE TABLE IF NOT EXISTS orders (
    order_id               VARCHAR(32)    NOT NULL,
    customer_id            VARCHAR(20)    NOT NULL,
    store_id               VARCHAR(20)    NOT NULL,
    rider_id               VARCHAR(20)    NOT NULL,
    city                   VARCHAR(32)    NOT NULL,
    raw_city               VARCHAR(64)    NOT NULL,
    created_at_ist         DATETIME       NOT NULL,
    original_created_at    VARCHAR(40)    NOT NULL,
    source_system          VARCHAR(32)    NOT NULL,
    was_utc                TINYINT(1)     NOT NULL DEFAULT 0,
    status                 VARCHAR(20)    NOT NULL,
    gmv                    DECIMAL(10,2)  NOT NULL,
    discount               DECIMAL(10,2)  NOT NULL DEFAULT 0.00,
    delivery_fee           DECIMAL(10,2)  NOT NULL DEFAULT 0.00,
    promo_code             VARCHAR(32)    NULL,
    promised_minutes       SMALLINT       NOT NULL,
    delivered_minutes      DECIMAL(6,2)   NULL,
    operating_date         DATE           NOT NULL,
    order_hour             TINYINT UNSIGNED NOT NULL,
    hour_band              VARCHAR(16)    NOT NULL,
    week_number            TINYINT UNSIGNED NOT NULL,
    is_night               TINYINT(1)     NOT NULL DEFAULT 0,
    is_post_launch         TINYINT(1)     NOT NULL DEFAULT 0,
    is_on_time             TINYINT(1)     NULL,
    PRIMARY KEY (order_id),
    CONSTRAINT fk_orders_customer FOREIGN KEY (customer_id) REFERENCES customers (customer_id),
    CONSTRAINT fk_orders_store    FOREIGN KEY (store_id)    REFERENCES stores (store_id),
    CONSTRAINT fk_orders_rider    FOREIGN KEY (rider_id)    REFERENCES riders (rider_id),
    CONSTRAINT fk_orders_promo    FOREIGN KEY (promo_code)  REFERENCES promotions (promo_code),
    CONSTRAINT chk_orders_status  CHECK (status IN ('DELIVERED', 'CANCELLED')),
    CONSTRAINT chk_orders_hour    CHECK (order_hour <= 23),
    CONSTRAINT chk_orders_gmv     CHECK (gmv >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 9. Refunds
CREATE TABLE IF NOT EXISTS refunds (
    refund_id       VARCHAR(40)   NOT NULL,
    order_id        VARCHAR(32)   NOT NULL,
    refunded_at_ist DATETIME      NOT NULL,
    source_system   VARCHAR(32)   NOT NULL,
    was_utc         TINYINT(1)    NOT NULL DEFAULT 0,
    refund_amount   DECIMAL(10,2) NOT NULL,
    is_full_refund  TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (refund_id),
    UNIQUE KEY uq_refunds_order_id (order_id),
    CONSTRAINT fk_refunds_order  FOREIGN KEY (order_id) REFERENCES orders (order_id),
    CONSTRAINT chk_refund_amount CHECK (refund_amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 10. Store-Night operating costs (16 stores x 56 nights = 896 rows)
CREATE TABLE IF NOT EXISTS store_night_costs (
    store_id       VARCHAR(20)   NOT NULL,
    operating_date DATE          NOT NULL,
    city           VARCHAR(32)   NOT NULL,
    night_cost_inr DECIMAL(10,2) NOT NULL,
    order_count    INT UNSIGNED  NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id, operating_date),
    CONSTRAINT fk_snc_store FOREIGN KEY (store_id) REFERENCES stores (store_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 11. Import run tracking
CREATE TABLE IF NOT EXISTS import_runs (
    run_id                    VARCHAR(64) NOT NULL,
    status                    VARCHAR(24) NOT NULL,
    started_at                DATETIME    NOT NULL,
    completed_at              DATETIME    NULL,
    raw_row_count             INT         NOT NULL DEFAULT 0,
    utc_raw_row_count         INT         NOT NULL DEFAULT 0,
    duplicate_rows_removed    INT         NOT NULL DEFAULT 0,
    test_rows_removed         INT         NOT NULL DEFAULT 0,
    cancelled_orders_count    INT         NOT NULL DEFAULT 0,
    refund_rows_loaded        INT         NOT NULL DEFAULT 0,
    cleaned_delivered_count   INT         NOT NULL DEFAULT 0,
    city_corrections_count    INT         NOT NULL DEFAULT 0,
    invalid_records_count     INT         NOT NULL DEFAULT 0,
    message                   TEXT        NULL,
    PRIMARY KEY (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 12. Data quality & cleaning audit logs
CREATE TABLE IF NOT EXISTS data_quality_logs (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    import_run_id    VARCHAR(64)     NOT NULL,
    stage            VARCHAR(32)     NOT NULL,
    issue_type       VARCHAR(64)     NOT NULL,
    description      VARCHAR(500)    NOT NULL,
    records_affected INT             NOT NULL DEFAULT 0,
    sample_details   JSON            NULL,
    logged_at        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT fk_dql_run FOREIGN KEY (import_run_id) REFERENCES import_runs (run_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Seed reference promotions safely without overwriting existing tables
INSERT INTO promotions (promo_code, description, discount_pct, max_discount_inr, applies_to)
VALUES
    ('SAVE15',  'Daytime 15% off capped at INR 75',  15.00, 75.00, 'DAY'),
    ('NIGHT15', 'Night Owl 15% off capped at INR 75', 15.00, 75.00, 'NIGHT')
ON DUPLICATE KEY UPDATE
    description      = VALUES(description),
    discount_pct     = VALUES(discount_pct),
    max_discount_inr = VALUES(max_discount_inr),
    applies_to       = VALUES(applies_to);

-- TiDB-native idempotent secondary indexes (no stored procedures required)
CREATE INDEX IF NOT EXISTS idx_orders_post_status_night ON orders (is_post_launch, status, is_night);
CREATE INDEX IF NOT EXISTS idx_orders_store_date_night ON orders (store_id, operating_date, is_night, status);
CREATE INDEX IF NOT EXISTS idx_orders_customer_post_night ON orders (customer_id, is_post_launch, is_night, status);
CREATE INDEX IF NOT EXISTS idx_snc_city_date ON store_night_costs (city, operating_date);
CREATE INDEX IF NOT EXISTS idx_exp_group ON experiment_assignments (experiment_group);
CREATE INDEX IF NOT EXISTS idx_customers_city ON customers (city);
CREATE INDEX IF NOT EXISTS idx_stores_city_night ON stores (city, night_enabled);
CREATE INDEX IF NOT EXISTS idx_riders_city ON riders (city);
CREATE INDEX IF NOT EXISTS idx_dql_run_stage ON data_quality_logs (import_run_id, stage);

-- Verification check
SELECT DATABASE() AS active_schema, VERSION() AS tidb_version;
SHOW TABLES;
