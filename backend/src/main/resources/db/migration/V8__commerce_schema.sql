-- Project 2 (Commerce) schema in one migration: cart, shipping, orders, payment, messaging.
-- It matches the Project 2 section of ERD.md table by table.
--
-- Columns marked "encrypted" are text: the application encrypts them (step 3), and ciphertext
-- ("v1:" + base64) is longer than the plaintext, so varchar(n) would truncate it.
-- Plaintext on purpose, because they are filtered, sorted or looked up: status, created_at,
-- order_ref, money, ship_country, stripe_payment_intent_id.

-- ============================================================================
-- Cart
-- ============================================================================

-- Guests and logged-in users share ONE table: the item logic is identical, and a merge on login
-- only has to move cart_item rows.
-- A guest is identified by a random token in an HttpOnly cookie; only its SHA-256 hash is stored,
-- so a database leak doesn't hand out working carts (same idea as refresh_tokens).
CREATE TABLE cart (
    cart_id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id          BIGINT      UNIQUE REFERENCES users (user_id) ON DELETE CASCADE,
    guest_token_hash VARCHAR(64) UNIQUE,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- exactly one owner: never both, never none
    CONSTRAINT cart_exactly_one_owner CHECK (num_nonnulls(user_id, guest_token_hash) = 1)
);

-- guest-cart cleanup job: find stale guest carts by last activity
CREATE INDEX idx_cart_guest_updated_at ON cart (updated_at) WHERE guest_token_hash IS NOT NULL;

-- No price column on purpose: the server always reads the current price from products,
-- so a client can never send one.
CREATE TABLE cart_item (
    cart_item_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cart_id      BIGINT      NOT NULL REFERENCES cart (cart_id) ON DELETE CASCADE,
    product_id   BIGINT      NOT NULL REFERENCES products (product_id) ON DELETE CASCADE,
    quantity     INT         NOT NULL CONSTRAINT cart_item_quantity_positive CHECK (quantity > 0),
    added_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- adding the same product again raises the quantity instead of creating a second row
    CONSTRAINT cart_item_unique_product UNIQUE (cart_id, product_id)
);

-- ============================================================================
-- Shipping
-- ============================================================================

-- Options offered at checkout. Reference data: orders copy name and price at order time,
-- so editing a row here never changes an old order. Prices are EUR, VAT-inclusive.
CREATE TABLE shipping_method (
    shipping_method_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code               VARCHAR(30)   NOT NULL UNIQUE,
    name               VARCHAR(100)  NOT NULL,
    price              NUMERIC(12,2) NOT NULL CONSTRAINT shipping_method_price_nonneg CHECK (price >= 0),
    min_days           INT           NOT NULL CONSTRAINT shipping_method_min_days_nonneg CHECK (min_days >= 0),
    max_days           INT           NOT NULL,
    -- a method that was used is deactivated, never deleted (orders reference it)
    active             BOOLEAN       NOT NULL DEFAULT TRUE,
    CONSTRAINT shipping_method_days_order CHECK (max_days >= min_days)
);

INSERT INTO shipping_method (code, name, price, min_days, max_days) VALUES
    ('PARCEL_LOCKER', 'Parcel locker',        2.99, 1, 3),
    ('COURIER',       'Courier to your door', 5.99, 1, 2),
    ('STORE_PICKUP',  'Store pickup',         0.00, 0, 1);

-- ============================================================================
-- Orders
-- ============================================================================

-- Everything an order shows is COPIED at order time (snapshot): contact, address, shipping method,
-- item names and prices. Changing a profile, a price or a shipping method later never rewrites
-- an old order.
CREATE TABLE orders (
    order_id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- public id for URLs, emails and Stripe metadata; the sequential order_id never leaves the backend
    order_ref            UUID          NOT NULL UNIQUE,
    -- NULL for guest orders, and after the user deleted their account (the order must survive)
    user_id              BIGINT        REFERENCES users (user_id) ON DELETE SET NULL,
    -- SHA-256 of the guest cookie token; authorises the guest's confirmation page
    guest_token_hash     VARCHAR(64),
    -- the same checkout request sent twice = one order
    idempotency_key      VARCHAR(100)  NOT NULL UNIQUE,
    status               VARCHAR(30)   NOT NULL,

    contact_email        TEXT          NOT NULL, -- encrypted
    contact_phone        TEXT          NOT NULL, -- encrypted
    first_name           TEXT          NOT NULL, -- encrypted
    last_name            TEXT          NOT NULL, -- encrypted
    ship_street          TEXT          NOT NULL, -- encrypted
    ship_postal_code     TEXT          NOT NULL, -- encrypted
    ship_city            TEXT          NOT NULL, -- encrypted
    ship_country         CHAR(2)       NOT NULL, -- ISO 3166-1 alpha-2

    shipping_method_id   BIGINT        NOT NULL REFERENCES shipping_method (shipping_method_id) ON DELETE RESTRICT,
    shipping_method_name VARCHAR(100)  NOT NULL, -- snapshot
    shipping_price       NUMERIC(12,2) NOT NULL CONSTRAINT orders_shipping_price_nonneg CHECK (shipping_price >= 0), -- snapshot
    subtotal             NUMERIC(12,2) NOT NULL CONSTRAINT orders_subtotal_nonneg CHECK (subtotal >= 0),
    total                NUMERIC(12,2) NOT NULL,
    currency             CHAR(3)       NOT NULL DEFAULT 'EUR',

    tracking_number      VARCHAR(50),  -- simulated, set when the order ships
    -- optimistic lock: a status change based on a stale read is rejected
    version              BIGINT        NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),

    -- the table only LISTS the statuses; which transitions are legal is the order module's job
    CONSTRAINT orders_status_valid CHECK (status IN (
        'PENDING_PAYMENT', 'PAYMENT_SUCCESSFUL', 'PAYMENT_FAILED', 'PROCESSING', 'SHIPPED',
        'DELIVERED', 'CANCELLED', 'REFUND_PENDING', 'REFUNDED')),
    -- backstop: a calculator bug fails the insert instead of storing wrong money
    CONSTRAINT orders_total_consistent CHECK (total = subtotal + shipping_price),
    -- an order belongs to a user OR a guest, never both (neither is allowed: deleted account)
    CONSTRAINT orders_not_user_and_guest CHECK (NOT (user_id IS NOT NULL AND guest_token_hash IS NOT NULL))
);

-- order history list (newest first) and the status filter
CREATE INDEX idx_orders_user_created ON orders (user_id, created_at DESC);
CREATE INDEX idx_orders_user_status  ON orders (user_id, status);
-- job that expires unpaid orders
CREATE INDEX idx_orders_pending_created ON orders (created_at) WHERE status = 'PENDING_PAYMENT';

CREATE TABLE order_item (
    order_item_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id      BIGINT        NOT NULL REFERENCES orders (order_id) ON DELETE CASCADE,
    -- NULL if the product is deleted later; the snapshot below keeps the line readable
    product_id    BIGINT        REFERENCES products (product_id) ON DELETE SET NULL,
    product_name  VARCHAR(255)  NOT NULL, -- snapshot
    unit_price    NUMERIC(12,2) NOT NULL CONSTRAINT order_item_unit_price_nonneg CHECK (unit_price >= 0), -- snapshot, VAT incl.
    quantity      INT           NOT NULL CONSTRAINT order_item_quantity_positive CHECK (quantity > 0),
    line_total    NUMERIC(12,2) NOT NULL,
    CONSTRAINT order_item_line_total_consistent CHECK (line_total = unit_price * quantity)
);

CREATE INDEX idx_order_item_order ON order_item (order_id);

-- Status timeline shown on the order detail page. One row per transition.
CREATE TABLE order_status_history (
    history_id  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    BIGINT       NOT NULL REFERENCES orders (order_id) ON DELETE CASCADE,
    from_status VARCHAR(30), -- NULL on the first row
    to_status   VARCHAR(30)  NOT NULL,
    source      VARCHAR(20)  NOT NULL CONSTRAINT order_status_history_source_valid CHECK (source IN ('USER', 'PAYMENT', 'SYSTEM')),
    note        VARCHAR(255), -- e.g. the decline code
    changed_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_order_status_history_order ON order_status_history (order_id, changed_at);

-- ============================================================================
-- Payment
-- ============================================================================

-- NEVER the card number or CVC: card data goes from the browser straight to Stripe. We keep only
-- Stripe's ids, the status, and the card brand + last 4 digits for display.
CREATE TABLE payment (
    payment_id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- one payment per order: a declined card is retried on the SAME PaymentIntent
    order_id                 BIGINT        NOT NULL UNIQUE REFERENCES orders (order_id) ON DELETE CASCADE,
    stripe_payment_intent_id VARCHAR(255)  NOT NULL UNIQUE, -- plaintext: the webhook looks the row up by it
    status                   VARCHAR(30)   NOT NULL,
    -- EUR with 2 decimals; converted to integer cents only at the Stripe call
    amount                   NUMERIC(12,2) NOT NULL CONSTRAINT payment_amount_positive CHECK (amount > 0),
    currency                 CHAR(3)       NOT NULL DEFAULT 'EUR',
    card_brand               TEXT,         -- encrypted
    card_last4               TEXT,         -- encrypted
    failure_code             VARCHAR(100), -- Stripe decline code, e.g. insufficient_funds
    stripe_refund_id         VARCHAR(255)  UNIQUE,
    refund_status            VARCHAR(30),
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- ============================================================================
-- Messaging (no foreign keys on purpose: infrastructure logs, not business data)
-- ============================================================================

-- Transactional outbox: written in the SAME transaction as the payment update; a relay publishes
-- the rows to RabbitMQ afterwards. published_at IS NULL = still to send.
-- payload must contain no personal data.
CREATE TABLE outbox_event (
    event_id       UUID         PRIMARY KEY, -- also the message id
    aggregate_type VARCHAR(50)  NOT NULL,    -- 'ORDER'
    aggregate_id   VARCHAR(100) NOT NULL,    -- order_ref
    event_type     VARCHAR(100) NOT NULL,    -- e.g. 'payment.succeeded'
    payload        JSONB        NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ,
    attempts       INT          NOT NULL DEFAULT 0
);

-- the relay picks the oldest unsent rows
CREATE INDEX idx_outbox_event_unpublished ON outbox_event (created_at) WHERE published_at IS NULL;

-- Which events a consumer has already handled. INSERT ... ON CONFLICT DO NOTHING tells a handler
-- atomically whether an event is new (1 row inserted) or a duplicate (0 rows).
-- Used by the webhook (Stripe evt_... ids) and by the queue consumer (outbox event ids).
CREATE TABLE processed_event (
    consumer     VARCHAR(50)  NOT NULL,
    event_id     VARCHAR(255) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
