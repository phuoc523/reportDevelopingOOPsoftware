CREATE TABLE IF NOT EXISTS orders (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,
    customer_id BIGINT NOT NULL,
    machine_id VARCHAR(100) NOT NULL,
    slot_id VARCHAR(100) NOT NULL,
    order_type VARCHAR(16) NOT NULL DEFAULT 'TRIAL',
    total_amount DECIMAL(19, 4) NOT NULL,
    currency CHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    INDEX idx_orders_created_at (created_at)
);

SET @order_type_exists = (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'orders'
      AND column_name = 'order_type'
);
SET @order_type_migration = IF(
    @order_type_exists = 0,
    'ALTER TABLE orders ADD COLUMN order_type VARCHAR(16) NOT NULL DEFAULT ''TRIAL''',
    'SELECT 1'
);
PREPARE order_type_statement FROM @order_type_migration;
EXECUTE order_type_statement;
DEALLOCATE PREPARE order_type_statement;

CREATE TABLE IF NOT EXISTS order_items (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    unit_price DECIMAL(19, 4) NOT NULL,
    quantity INT NOT NULL,
    line_total DECIMAL(19, 4) NOT NULL,
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS payments (
    reference VARCHAR(64) NOT NULL PRIMARY KEY,
    order_id BIGINT NOT NULL UNIQUE,
    amount DECIMAL(19, 4) NOT NULL,
    currency CHAR(3) NOT NULL,
    qr_payload TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    paid_at DATETIME(6) NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    INDEX idx_payments_status_expires_at (status, expires_at),
    CONSTRAINT fk_payments_order FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE
);

SET @payment_updated_at_exists = (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'payments'
      AND column_name = 'updated_at'
);
SET @payment_updated_at_migration = IF(
    @payment_updated_at_exists = 0,
    'ALTER TABLE payments ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)',
    'SELECT 1'
);
PREPARE payment_updated_at_statement FROM @payment_updated_at_migration;
EXECUTE payment_updated_at_statement;
DEALLOCATE PREPARE payment_updated_at_statement;

DROP TABLE IF EXISTS payment_event_outbox;

-- Stable, one-row-per-payment projection consumed by Apache NiFi.
-- The reporting transaction model has a single product_id, while an order can
-- technically contain multiple items. Kiosk orders currently contain one item;
-- MIN(product_id) keeps the projection deterministic if legacy multi-item data
-- is encountered instead of multiplying a payment into duplicate references.
CREATE OR REPLACE SQL SECURITY INVOKER VIEW reporting_payment_projection AS
SELECT
    p.reference,
    CAST(p.order_id AS CHAR) AS order_id,
    CASE
        WHEN o.tenant_id REGEXP '^[0-9]+$' THEN CAST(o.tenant_id AS UNSIGNED)
        ELSE NULL
    END AS tenant_id,
    CASE
        WHEN o.machine_id REGEXP '^[0-9]+$' THEN CAST(o.machine_id AS UNSIGNED)
        ELSE NULL
    END AS machine_id,
    CASE
        WHEN o.slot_id REGEXP '^[0-9]+$' THEN CAST(o.slot_id AS UNSIGNED)
        ELSE NULL
    END AS slot_id,
    (
        SELECT MIN(oi.product_id)
        FROM order_items oi
        WHERE oi.order_id = o.id
    ) AS product_id,
    CAST(p.amount AS DECIMAL(15, 2)) AS amount,
    UPPER(TRIM(p.currency)) AS currency,
    UPPER(TRIM(p.status)) AS status,
    p.created_at,
    p.paid_at,
    p.updated_at
FROM payments p
JOIN orders o ON o.id = p.order_id;

CREATE TABLE IF NOT EXISTS payment_callback_events (
    event_id VARCHAR(255) NOT NULL PRIMARY KEY,
    reference VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL,
    amount DECIMAL(19, 4) NOT NULL,
    currency CHAR(3) NOT NULL,
    payment_status VARCHAR(32) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    error_status INT NOT NULL,
    message VARCHAR(1000) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    INDEX idx_callback_events_reference (reference)
);

CREATE TABLE IF NOT EXISTS dispensing_commands (
    command_id VARCHAR(36) NOT NULL PRIMARY KEY,
    order_id BIGINT NOT NULL UNIQUE,
    payment_reference VARCHAR(64) NOT NULL,
    machine_id VARCHAR(100) NOT NULL,
    slot_id VARCHAR(100) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    result_received_at DATETIME(6) NULL,
    manual_review_required BOOLEAN NOT NULL,
    manual_review_reason VARCHAR(1000) NULL,
    CONSTRAINT fk_dispensing_order FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE,
    CONSTRAINT fk_dispensing_payment FOREIGN KEY (payment_reference) REFERENCES payments(reference) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS dispense_event_outbox (
    event_id VARCHAR(100) NOT NULL PRIMARY KEY,
    event_version INT NOT NULL,
    command_id VARCHAR(36) NOT NULL,
    tenant_id BIGINT NOT NULL,
    machine_id BIGINT NOT NULL,
    slot_id BIGINT NOT NULL,
    dispense_type VARCHAR(32) NOT NULL,
    dispense_result VARCHAR(32) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX idx_dispense_outbox_next_attempt (next_attempt_at),
    CONSTRAINT fk_dispense_outbox_command FOREIGN KEY (command_id)
        REFERENCES dispensing_commands(command_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS transaction_reviews (
    reference VARCHAR(64) NOT NULL PRIMARY KEY,
    order_id BIGINT NULL,
    reason VARCHAR(2000) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    resolved_at DATETIME(6) NULL
);
