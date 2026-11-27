# Entity Relationship Diagram — Technix

- **Project 1 (Foundation), V1–V7:** auth domain (users, refresh tokens, password reset tokens,
  email change tokens) and catalog domain (products, categories, brands, product images,
  filterable specs). CAPTCHA needs no table; Google sign-in and 2FA are stored as columns on
  `users`. See "Google sign-in", "Two-factor authentication" and "Excluded" below.
- **Project 2 (Commerce), V8:** cart, shipping, orders, payments, messaging. See
  [Project 2 — Commerce](#project-2--commerce-v8) below.

# Project 1 — Foundation (V1–V7)

Catalog scope: Technix, an electronics retailer selling Laptops and Phones (2 top-level
categories). Category-specific filterable specs (RAM, GPU, CPU, display size) use a
typed EAV model so new specs can be added later without schema changes.

## Diagram

```mermaid
erDiagram
    USERS {
        bigint user_id PK
        varchar email "unique, not null"
        varchar password "BCrypt hash, nullable (null = Google-only account)"
        varchar role "not null"
        varchar google_sub "unique, nullable, Google ID token sub claim"
        timestamptz password_changed_at "nullable, older access tokens are rejected"
        varchar first_name "nullable"
        varchar last_name "nullable"
        varchar phone "nullable"
        varchar street "nullable"
        varchar postal_code "nullable"
        varchar city "nullable"
        varchar country "nullable"
        varchar totp_secret "nullable, AES-GCM encrypted 2FA secret"
        boolean totp_enabled "not null, default false"
        bigint totp_last_used_step "nullable, blocks code replay"
    }
    REFRESH_TOKENS {
        bigint token_id PK
        uuid family_id "not null"
        varchar token_hash "unique, not null"
        bigint user_id FK
        boolean revoked "not null, default false"
        timestamp expiry_date "not null"
    }
    PASSWORD_RESET_TOKENS {
        bigint token_id PK
        varchar token_hash "unique, not null"
        bigint user_id FK
        timestamp expiry_date "not null"
        boolean used "not null, default false"
    }
    EMAIL_CHANGE_TOKENS {
        bigint token_id PK
        varchar token_hash "unique, not null"
        bigint user_id FK
        varchar new_email "not null"
        timestamp expiry_date "not null"
    }
    CATEGORIES {
        bigint category_id PK
        varchar name "not null"
        bigint parent_id FK "nullable, self-reference"
    }
    BRANDS {
        bigint brand_id PK
        varchar name "not null"
    }
    PRODUCTS {
        bigint product_id PK
        varchar name "not null, doubles as model identifier"
        text description
        decimal price "not null, CHECK price >= 0"
        int stock_quantity "not null, CHECK stock_quantity >= 0"
        bigint category_id FK
        bigint brand_id FK
        decimal weight_kg "metric only, imperial derived in API layer"
        decimal length_cm
        decimal width_cm
        decimal height_cm
        decimal average_rating "CHECK 0 <= average_rating <= 5"
        int rating_count "not null, default 0"
    }
    PRODUCT_IMAGES {
        bigint image_id PK
        bigint product_id FK
        varchar url "not null"
        varchar cloudinary_public_id
        int display_order "not null, default 0"
    }
    SPECS {
        bigint spec_id PK
        varchar key "unique, not null, e.g. ram_gb"
        varchar label "not null, e.g. RAM (GB)"
        varchar data_type "not null, NUMBER/TEXT/ENUM"
        varchar unit "nullable, e.g. GB, in"
        boolean filterable "not null, default true"
    }
    CATEGORY_SPECS {
        bigint category_id FK
        bigint spec_id FK
    }
    PRODUCT_SPEC_VALUES {
        bigint id PK
        bigint product_id FK
        bigint spec_id FK
        decimal value_number "nullable, used when spec.data_type = NUMBER"
        varchar value_text "nullable, used when spec.data_type = TEXT/ENUM"
    }

    USERS ||--o{ REFRESH_TOKENS : "has"
    USERS ||--o{ PASSWORD_RESET_TOKENS : "requests"
    USERS ||--o{ EMAIL_CHANGE_TOKENS : "requests"
    CATEGORIES ||--o{ CATEGORIES : "parent of"
    CATEGORIES ||--o{ PRODUCTS : "classifies"
    BRANDS ||--o{ PRODUCTS : "makes"
    PRODUCTS ||--o{ PRODUCT_IMAGES : "has"
    CATEGORIES ||--o{ CATEGORY_SPECS : "offers filter"
    SPECS ||--o{ CATEGORY_SPECS : "applies to"
    PRODUCTS ||--o{ PRODUCT_SPEC_VALUES : "has"
    SPECS ||--o{ PRODUCT_SPEC_VALUES : "defines"
```

## Relationships — cardinality and modality

| Relationship | Cardinality | Modality |
|---|---|---|
| User → RefreshToken | 1 user : 0..N tokens | Mandatory on token side (a token always has a user); in practice 1..N on the user side since `register()`/`login()` issue one immediately |
| User → PasswordResetToken | 1 user : 0..N tokens | Mandatory on token side; optional on user side (most users never request a reset) |
| User → EmailChangeToken | 1 user : 0..1 tokens in practice (0..N in the schema) | Mandatory on token side; optional on user side. A new request deletes the older one, so only the newest link works |
| Category → Category (self-ref) | 1 parent : 0..N children | Optional — root categories have `parent_id = null` |
| Category → Product | 1 category : 0..N products | Mandatory on product side; optional on category side (a category can exist with zero products) |
| Brand → Product | 1 brand : 0..N products | Same shape as Category → Product |
| Product → ProductImage | 1 product : 0..N images | Mandatory on image side; optional on product side at the DB level (Postgres can't enforce "≥1 child row" without a trigger) |
| Category ↔ Spec (via CategorySpecs) | M categories : N specs | Optional both sides — a spec may apply to multiple categories (e.g. `ram_gb`, `display_size_in` apply to both Phones and Laptops); a category may have zero specs if none are configured yet |
| Product → ProductSpecValue | 1 product : 0..N values | Mandatory on value side; optional on product side (a product may not have a value for every spec) |
| Spec → ProductSpecValue | 1 spec : 0..N values | Mandatory on value side; optional on spec side (a spec may not yet be used by any product) |

Note on shared specs: `price` and specs like `display_size_in` are single, category-agnostic
columns/rows — the numeric range naturally differs per category (phones ~5-7in, laptops
~13-17in) without needing separate definitions per category. What scopes results to one
category is the `category_id` filter applied alongside the spec filter, not separate storage.
This matches how real faceted-search systems (e.g. Magento's EAV-based layered navigation)
handle it.

## Indexes (beyond PK/unique, for faceted search and sort performance)

- `products(category_id)`, `products(brand_id)` — facet filters
- `products(price)`, `products(average_rating)` — range filter and sort
- `products(name)` — GIN/trigram (`pg_trgm`) index for search suggestions
- `categories(parent_id)` — hierarchy traversal
- `refresh_tokens(family_id)` — required by the bulk `revokeAllByFamilyId` update
- `email_change_tokens(user_id)` — `deleteByUser` runs on every new email-change request
- `product_spec_values(spec_id, value_number)` — numeric spec range filters (RAM, display size)
- `product_spec_values(spec_id, value_text)` — text/enum spec filters (CPU, GPU)

## Google sign-in (V3 migration)

- `users.password` became nullable: a Google-only account has no password, and `/login`
  rejects any account whose password is null.
- `users.google_sub` stores Google's permanent user id (the ID token's `sub` claim). Users
  are matched by `sub`, never by email, because a Google account's email can change.
  Postgres `UNIQUE` allows many NULLs, so password-only accounts don't collide.
- A column instead of a separate `oauth_identities` table: with only one provider, a table
  would add a join for no benefit. If a second provider (e.g. Facebook) is added, moving to
  an `oauth_identities` table (provider + external id → user, 1 user : 0..N identities) is
  the cleaner design.
- Existing password accounts are never auto-linked to a Google identity, because
  registration doesn't prove email ownership (see `AuthService.googleLogin`).

## Password change time (V4 migration)

- `users.password_changed_at` records when the password last changed. The JWT filter rejects
  any access token whose `iat` (issued-at) is older, so a password reset ends every existing
  session, not only the refresh tokens. `NULL` = never changed.

## User profile (V5 migration)

- `first_name`, `last_name`, `phone`, `street`, `postal_code`, `city` and `country` live directly
  on `users`. They are all **nullable**: registration only needs an email (GDPR data
  minimisation). Checkout (Project 2) will require them; `User.hasDetailsForOrdering()` already
  checks this.
- The separate `Customer` placeholder entity was dropped. It would have been a 1:1 copy of
  `users`, and a 1:1 table only pays off when the data has its own lifecycle. Orders will instead
  **copy** the delivery address at order time (snapshot pattern), so changing your profile later
  never rewrites old orders.

## Two-factor authentication (V6 migration)

- Columns on `users`, not a separate table: each user has at most one authenticator, and the
  data has no lifecycle of its own.
- `totp_secret` is **encrypted**, not hashed: to check a code, the server has to read the secret
  back and compute `HMAC(secret, time)`. A hash can't be read back.
- `totp_enabled` stays false while setup is pending (a secret exists, but no code has confirmed it yet).
- `totp_last_used_step` stores the 30-second step of the last accepted code. A code is only
  accepted for a later step, so the same code can't be used twice.
- Login challenges and failed-attempt counters live in memory (short-lived, no need for durability).

## Email change tokens (V7 migration)

- A pending email change is stored in its own table, not on `users`, because it has its own
  lifecycle: it is created, it expires, and it is deleted once used. `users.email` only changes
  when the link is confirmed.
- `token_hash` = SHA-256 of the link token (same pattern as password reset), so a database
  leak doesn't expose working links.
- `new_email` is not unique: the address is checked when the change is requested and again
  when it is confirmed, because someone may register it in between.
- `ON DELETE CASCADE`: deleting the account removes pending requests in the same transaction.

## Excluded from this schema

- **CAPTCHA** — stateless, verified server-side per request, no persistence needed.
- **2FA recovery codes** — not built yet; would be a `user_recovery_codes` table (1 user : 0..N hashed codes).
- **Order / ShoppingCart**: added in Project 2, see below.

## DBML (for dbdiagram.io)

```dbml
Table users {
  user_id bigint [pk, increment]
  email varchar [unique, not null]
  password varchar [null, note: 'BCrypt hash; null = Google-only account']
  role varchar [not null]
  google_sub varchar [unique, null, note: 'Google ID token sub claim']
  password_changed_at timestamptz [null, note: 'access tokens issued before this are rejected']
  first_name varchar(50) [null]
  last_name varchar(50) [null]
  phone varchar(20) [null]
  street varchar(100) [null]
  postal_code varchar(20) [null]
  city varchar(50) [null]
  country varchar(56) [null]
  totp_secret varchar(255) [null, note: 'AES-GCM encrypted; null = 2FA never set up']
  totp_enabled boolean [not null, default: false]
  totp_last_used_step bigint [null, note: 'last accepted 30 s step; blocks replay']
}

Table refresh_tokens {
  token_id bigint [pk, increment]
  family_id uuid [not null]
  token_hash varchar [unique, not null]
  user_id bigint [not null]
  revoked boolean [not null, default: false]
  expiry_date timestamp [not null]

  indexes {
    family_id
  }
}

Table password_reset_tokens {
  token_id bigint [pk, increment]
  token_hash varchar [unique, not null]
  user_id bigint [not null]
  expiry_date timestamp [not null]
  used boolean [not null, default: false]
}

Table email_change_tokens {
  token_id bigint [pk, increment]
  token_hash varchar [unique, not null]
  user_id bigint [not null]
  new_email varchar(255) [not null]
  expiry_date timestamp [not null]

  indexes {
    user_id
  }
}

Table categories {
  category_id bigint [pk, increment]
  name varchar [not null]
  parent_id bigint [null]

  indexes {
    parent_id
  }
}

Table brands {
  brand_id bigint [pk, increment]
  name varchar [not null]
}

Table products {
  product_id bigint [pk, increment]
  name varchar [not null, note: 'doubles as model identifier']
  description text
  price decimal(10,2) [not null, note: 'CHECK price >= 0']
  stock_quantity int [not null, note: 'CHECK stock_quantity >= 0']
  category_id bigint [not null]
  brand_id bigint [not null]
  weight_kg decimal(8,3) [null, note: 'metric stored; imperial derived in API layer']
  length_cm decimal(8,2) [null]
  width_cm decimal(8,2) [null]
  height_cm decimal(8,2) [null]
  average_rating decimal(3,2) [null, note: 'CHECK 0 <= average_rating <= 5']
  rating_count int [not null, default: 0]

  indexes {
    category_id
    brand_id
    price
    average_rating
    name [type: gin, note: 'pg_trgm, for search suggestions']
  }
}

Table product_images {
  image_id bigint [pk, increment]
  product_id bigint [not null]
  url varchar [not null]
  cloudinary_public_id varchar [null]
  display_order int [not null, default: 0]
}

Table specs {
  spec_id bigint [pk, increment]
  key varchar [unique, not null, note: 'e.g. ram_gb']
  label varchar [not null, note: 'e.g. RAM (GB)']
  data_type varchar [not null, note: 'NUMBER / TEXT / ENUM']
  unit varchar [null, note: 'e.g. GB, in']
  filterable boolean [not null, default: true]
}

Table category_specs {
  category_id bigint [not null]
  spec_id bigint [not null]

  indexes {
    (category_id, spec_id) [pk]
  }
}

Table product_spec_values {
  id bigint [pk, increment]
  product_id bigint [not null]
  spec_id bigint [not null]
  value_number decimal(12,2) [null, note: 'used when spec.data_type = NUMBER']
  value_text varchar [null, note: 'used when spec.data_type = TEXT/ENUM']

  indexes {
    (product_id, spec_id) [unique]
    (spec_id, value_number)
    (spec_id, value_text)
  }
}

Ref: refresh_tokens.user_id > users.user_id [delete: cascade]
Ref: password_reset_tokens.user_id > users.user_id [delete: cascade]
Ref: email_change_tokens.user_id > users.user_id [delete: cascade]
Ref: categories.parent_id > categories.category_id [delete: restrict]
Ref: products.category_id > categories.category_id [delete: restrict]
Ref: products.brand_id > brands.brand_id [delete: restrict]
Ref: product_images.product_id > products.product_id [delete: cascade]
Ref: category_specs.category_id > categories.category_id [delete: cascade]
Ref: category_specs.spec_id > specs.spec_id [delete: cascade]
Ref: product_spec_values.product_id > products.product_id [delete: cascade]
Ref: product_spec_values.spec_id > specs.spec_id [delete: cascade]
```

# Project 2 — Commerce (V8)

`USERS` and `PRODUCTS` are the P1 tables; only their keys are shown here.

## Diagram

```mermaid
erDiagram
    USERS {
        bigint user_id PK
    }
    PRODUCTS {
        bigint product_id PK
        int stock_quantity "CHECK >= 0, last-resort oversell guard"
    }
    CART {
        bigint cart_id PK
        bigint user_id FK, UK "nullable, ON DELETE CASCADE"
        varchar guest_token_hash UK "nullable, SHA-256 of the guest cookie"
        timestamptz created_at "not null"
        timestamptz updated_at "not null, guest carts expire from here"
    }
    CART_ITEM {
        bigint cart_item_id PK
        bigint cart_id FK "ON DELETE CASCADE"
        bigint product_id FK "ON DELETE CASCADE"
        int quantity "CHECK quantity > 0"
        timestamptz added_at "not null"
    }
    SHIPPING_METHOD {
        bigint shipping_method_id PK
        varchar code UK "PARCEL_LOCKER, COURIER, STORE_PICKUP"
        varchar name "not null"
        numeric price "numeric(12,2), CHECK >= 0, VAT incl."
        int min_days "not null"
        int max_days "CHECK max_days >= min_days"
        boolean active "not null, default true"
    }
    ORDERS {
        bigint order_id PK
        uuid order_ref UK "public id: URLs, emails, Stripe metadata"
        bigint user_id FK "nullable, ON DELETE SET NULL"
        varchar guest_token_hash "nullable, authorises guest confirmation page"
        varchar idempotency_key UK "not null"
        varchar status "plaintext, indexed, CHECK in state list"
        text contact_email "encrypted"
        text contact_phone "encrypted"
        text first_name "encrypted"
        text last_name "encrypted"
        text ship_street "encrypted"
        text ship_postal_code "encrypted"
        text ship_city "encrypted"
        varchar ship_country "ISO 3166-1 alpha-2, plaintext"
        bigint shipping_method_id FK "ON DELETE RESTRICT"
        varchar shipping_method_name "snapshot"
        numeric shipping_price "snapshot, numeric(12,2)"
        numeric subtotal "numeric(12,2)"
        numeric total "CHECK total = subtotal + shipping_price"
        char currency "EUR"
        varchar tracking_number "nullable, set on SHIPPED"
        bigint version "optimistic lock for status changes"
        timestamptz created_at "plaintext, indexed"
        timestamptz updated_at "not null"
    }
    ORDER_ITEM {
        bigint order_item_id PK
        bigint order_id FK "ON DELETE CASCADE"
        bigint product_id FK "nullable, ON DELETE SET NULL"
        varchar product_name "snapshot"
        numeric unit_price "snapshot, VAT incl."
        int quantity "CHECK quantity > 0"
        numeric line_total "CHECK = unit_price * quantity"
    }
    ORDER_STATUS_HISTORY {
        bigint history_id PK
        bigint order_id FK "ON DELETE CASCADE"
        varchar from_status "nullable on the first row"
        varchar to_status "not null"
        varchar source "USER, PAYMENT, SYSTEM"
        varchar note "nullable, e.g. decline code"
        timestamptz changed_at "not null"
    }
    PAYMENT {
        bigint payment_id PK
        bigint order_id FK, UK "ON DELETE CASCADE"
        varchar stripe_payment_intent_id UK "plaintext, webhook looks it up"
        varchar status "plaintext"
        numeric amount "EUR; cents only at the Stripe call"
        char currency "EUR"
        text card_brand "encrypted"
        text card_last4 "encrypted"
        varchar failure_code "nullable, Stripe decline code"
        varchar stripe_refund_id UK "nullable"
        varchar refund_status "nullable"
        timestamptz created_at "not null"
        timestamptz updated_at "not null"
    }
    OUTBOX_EVENT {
        uuid event_id PK "also the message id"
        varchar aggregate_type "ORDER"
        varchar aggregate_id "order_ref"
        varchar event_type "e.g. payment.succeeded"
        jsonb payload "no PII"
        timestamptz created_at "not null"
        timestamptz published_at "null = not sent yet"
        int attempts "not null, default 0"
    }
    PROCESSED_EVENT {
        varchar consumer PK "stripe-webhook, order-payment-status"
        varchar event_id PK "Stripe evt_... or outbox uuid"
        timestamptz processed_at "not null"
    }

    USERS ||--o| CART : "owns (logged in)"
    CART ||--o{ CART_ITEM : "contains"
    PRODUCTS ||--o{ CART_ITEM : "is in"
    USERS |o--o{ ORDERS : "places"
    SHIPPING_METHOD ||--o{ ORDERS : "ships"
    ORDERS ||--|{ ORDER_ITEM : "contains"
    PRODUCTS |o--o{ ORDER_ITEM : "snapshot of"
    ORDERS ||--|{ ORDER_STATUS_HISTORY : "timeline"
    ORDERS ||--o| PAYMENT : "paid by"
```

`OUTBOX_EVENT` and `PROCESSED_EVENT` have no foreign keys on purpose (see below).

## Relationships — cardinality and modality

| Relationship | Cardinality | Modality |
|---|---|---|
| User → Cart | 1 : 0..1 | Optional both sides. `cart.user_id` is unique, so a user has at most one cart |
| Cart owner | user **xor** guest | `CHECK (num_nonnulls(user_id, guest_token_hash) = 1)`: exactly one owner, never both, never none |
| Cart → CartItem | 1 : 0..N | Mandatory on item side. `UNIQUE (cart_id, product_id)`: adding the same product again raises the quantity |
| Product → CartItem | 1 : 0..N | Mandatory on item side |
| User → Order | 0..1 : 0..N | Optional on order side: guest orders, and orders whose user deleted the account. `CHECK (NOT (user_id IS NOT NULL AND guest_token_hash IS NOT NULL))`: never both owners |
| ShippingMethod → Order | 1 : 0..N | Mandatory on order side. `RESTRICT`: a used method is deactivated (`active = false`), never deleted |
| Order → OrderItem | 1 : 1..N | Mandatory both sides (an order without lines is never written; the DB can't enforce ≥1 without a trigger) |
| Product → OrderItem | 0..1 : 0..N | Optional on item side: the snapshot survives a deleted product |
| Order → OrderStatusHistory | 1 : 1..N | The first row is written together with the order |
| Order → Payment | 1 : 0..1 | Optional: a payment row appears once the PaymentIntent exists. `payment.order_id` is unique |

## Design notes

**Cart**
- One `cart` table for guests and users, not two tables. The item logic is the same, and a merge
  on login only moves `cart_item` rows.
- The guest cookie holds a random token; the DB stores only its SHA-256 hash (same pattern as
  refresh tokens), so a DB leak doesn't expose live carts.
- `cart_item` has **no price column**. The server reads the current price from `products`, so a
  client can't send one.

**Orders**
- **Snapshot:** `order_item` copies name and unit price, and `orders` copies the address and the
  shipping method. A price change tomorrow doesn't rewrite yesterday's order.
- `order_ref` (UUID) is the public id. The sequential `order_id` never leaves the backend, so
  order numbers can't be guessed.
- `idempotency_key` is unique: the same checkout request sent twice creates one order.
- `version` lets the state machine reject a status change based on a stale read (consumer and
  user cancel at the same moment).
- `CHECK total = subtotal + shipping_price` and `CHECK line_total = unit_price * quantity` are a
  backstop: a calculator bug fails the insert instead of storing wrong money.
- Status values: `PENDING_PAYMENT`, `PAYMENT_SUCCESSFUL`, `PAYMENT_FAILED`, `PROCESSING`,
  `SHIPPED`, `DELIVERED`, `CANCELLED`, `REFUND_PENDING`, `REFUNDED`. The CHECK only lists them;
  which transitions are legal lives in the order module (state machine).

**Money**
- EUR, `numeric(12,2)`, prices VAT-inclusive (B2C). Shipping is VAT-inclusive too: in EU B2C
  sales shipping follows the VAT rate of the goods. No VAT breakdown is stored in P2.

**Encryption at rest (step 3)**
- Encrypted columns are `text` from their first migration: the ciphertext (`v1:` + base64) is
  longer than the plaintext, so `varchar(n)` would truncate it.
- Encrypted columns can't be filtered, sorted or indexed. Plaintext on purpose: `status`,
  `created_at`, `order_ref`, `stripe_payment_intent_id` (the webhook looks it up), money columns
  (totals and filters), `ship_country` (2-letter code, not personal on its own).
- The `users` address and phone columns get the same treatment in step 3 (a later migration, V9+).

**Payment**
- Never the card number or CVC: only Stripe ids, status, brand and last 4 digits.
- One payment per order (`order_id` unique). A declined card is retried on the **same**
  PaymentIntent (client-confirm flow), so no second row is needed.

**Messaging**
- `outbox_event` is written in the same transaction as the payment update, and a relay publishes
  it to RabbitMQ afterwards. `published_at IS NULL` = still to send.
- `processed_event` has primary key `(consumer, event_id)`. `INSERT … ON CONFLICT DO NOTHING`
  tells a handler atomically whether it has already seen an event: 1 row inserted = new, 0 =
  duplicate. The webhook and the queue consumer use the same table with a different `consumer`.
- No FKs on these two: they are infrastructure logs, `event_id` is often a Stripe id with no
  row of ours, and an FK would make the relay block on order-row locks.

**Stock**
- No reservation table: `products.stock_quantity` is decremented when the order is placed, and
  restored on failure or cancel. `CHECK stock_quantity >= 0` is the last-resort guard against
  overselling.

**Account deletion**
- `cart.user_id ON DELETE CASCADE`: the cart goes with the account.
- `orders.user_id ON DELETE SET NULL`: orders, lines, payments and history stay. The accountant
  still sees amounts, items and payment status. The encrypted contact snapshot stays too, because
  accounting law requires keeping sales records (Estonia: 7 years).

## Indexes (beyond PK/unique)

- `orders(user_id, created_at DESC)`: order history list
- `orders(user_id, status)`: status filter
- `orders(created_at) WHERE status = 'PENDING_PAYMENT'`: job that expires unpaid orders
- `order_item(order_id)`, `order_status_history(order_id, changed_at)`
- `cart(updated_at) WHERE guest_token_hash IS NOT NULL`: guest-cart cleanup job
- `outbox_event(created_at) WHERE published_at IS NULL`: relay picks the oldest unsent rows

## DBML (for dbdiagram.io)

```dbml
// P1 tables, keys only, so the refs below resolve (full definitions are in the P1 block above)
Table users {
  user_id bigint [pk]
}

Table products {
  product_id bigint [pk]
}

Table cart {
  cart_id bigint [pk, increment]
  user_id bigint [unique, null]
  guest_token_hash varchar(64) [unique, null, note: 'SHA-256 of the guest cookie token']
  created_at timestamptz [not null]
  updated_at timestamptz [not null]
  Note: 'CHECK num_nonnulls(user_id, guest_token_hash) = 1'

  indexes {
    updated_at [note: 'partial: WHERE guest_token_hash IS NOT NULL']
  }
}

Table cart_item {
  cart_item_id bigint [pk, increment]
  cart_id bigint [not null]
  product_id bigint [not null]
  quantity int [not null, note: 'CHECK quantity > 0']
  added_at timestamptz [not null]

  indexes {
    (cart_id, product_id) [unique]
  }
}

Table shipping_method {
  shipping_method_id bigint [pk, increment]
  code varchar(30) [unique, not null]
  name varchar(100) [not null]
  price numeric(12,2) [not null, note: 'CHECK price >= 0, VAT incl.']
  min_days int [not null]
  max_days int [not null, note: 'CHECK max_days >= min_days']
  active boolean [not null, default: true]
}

Table orders {
  order_id bigint [pk, increment]
  order_ref uuid [unique, not null]
  user_id bigint [null]
  guest_token_hash varchar(64) [null]
  idempotency_key varchar(100) [unique, not null]
  status varchar(30) [not null]
  contact_email text [not null, note: 'encrypted']
  contact_phone text [not null, note: 'encrypted']
  first_name text [not null, note: 'encrypted']
  last_name text [not null, note: 'encrypted']
  ship_street text [not null, note: 'encrypted']
  ship_postal_code text [not null, note: 'encrypted']
  ship_city text [not null, note: 'encrypted']
  ship_country char(2) [not null]
  shipping_method_id bigint [not null]
  shipping_method_name varchar(100) [not null]
  shipping_price numeric(12,2) [not null]
  subtotal numeric(12,2) [not null]
  total numeric(12,2) [not null, note: 'CHECK total = subtotal + shipping_price']
  currency char(3) [not null, default: 'EUR']
  tracking_number varchar(50) [null]
  version bigint [not null, default: 0]
  created_at timestamptz [not null]
  updated_at timestamptz [not null]
  Note: 'CHECK NOT (user_id IS NOT NULL AND guest_token_hash IS NOT NULL)'

  indexes {
    (user_id, created_at)
    (user_id, status)
    created_at [note: "partial: WHERE status = 'PENDING_PAYMENT'"]
  }
}

Table order_item {
  order_item_id bigint [pk, increment]
  order_id bigint [not null]
  product_id bigint [null]
  product_name varchar(255) [not null]
  unit_price numeric(12,2) [not null]
  quantity int [not null, note: 'CHECK quantity > 0']
  line_total numeric(12,2) [not null, note: 'CHECK line_total = unit_price * quantity']

  indexes {
    order_id
  }
}

Table order_status_history {
  history_id bigint [pk, increment]
  order_id bigint [not null]
  from_status varchar(30) [null]
  to_status varchar(30) [not null]
  source varchar(20) [not null]
  note varchar(255) [null]
  changed_at timestamptz [not null]

  indexes {
    (order_id, changed_at)
  }
}

Table payment {
  payment_id bigint [pk, increment]
  order_id bigint [unique, not null]
  stripe_payment_intent_id varchar(255) [unique, not null]
  status varchar(30) [not null]
  amount numeric(12,2) [not null]
  currency char(3) [not null, default: 'EUR']
  card_brand text [null, note: 'encrypted']
  card_last4 text [null, note: 'encrypted']
  failure_code varchar(100) [null]
  stripe_refund_id varchar(255) [unique, null]
  refund_status varchar(30) [null]
  created_at timestamptz [not null]
  updated_at timestamptz [not null]
}

Table outbox_event {
  event_id uuid [pk]
  aggregate_type varchar(50) [not null]
  aggregate_id varchar(100) [not null]
  event_type varchar(100) [not null]
  payload jsonb [not null]
  created_at timestamptz [not null]
  published_at timestamptz [null]
  attempts int [not null, default: 0]

  indexes {
    created_at [note: 'partial: WHERE published_at IS NULL']
  }
}

Table processed_event {
  consumer varchar(50) [not null]
  event_id varchar(255) [not null]
  processed_at timestamptz [not null]

  indexes {
    (consumer, event_id) [pk]
  }
}

Ref: cart.user_id - users.user_id [delete: cascade]
Ref: cart_item.cart_id > cart.cart_id [delete: cascade]
Ref: cart_item.product_id > products.product_id [delete: cascade]
Ref: orders.user_id > users.user_id [delete: set null]
Ref: orders.shipping_method_id > shipping_method.shipping_method_id [delete: restrict]
Ref: order_item.order_id > orders.order_id [delete: cascade]
Ref: order_item.product_id > products.product_id [delete: set null]
Ref: order_status_history.order_id > orders.order_id [delete: cascade]
Ref: payment.order_id - orders.order_id [delete: cascade]
```
