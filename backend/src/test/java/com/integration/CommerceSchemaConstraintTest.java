package com.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Proves the DATABASE refuses bad commerce data, whatever the application code does. Plain SQL on
// purpose: going through entities or services would let app-level validation reject the value
// before the constraint is ever reached. Rows are never cleaned up; every test uses fresh
// UUID-based values so tests don't collide on the shared container.
class CommerceSchemaConstraintTest extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbc;

    // ---------- cart ----------

    @Test
    void cart_withUserOnly_isAccepted() {
        insertCart(newUser(), null);
    }

    @Test
    void cart_withGuestOnly_isAccepted() {
        insertCart(null, newToken());
    }

    @Test
    void cart_withBothOwners_isRejected() {
        Long userId = newUser();
        assertThatThrownBy(() -> insertCart(userId, newToken()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("cart_exactly_one_owner");
    }

    @Test
    void cart_withNoOwner_isRejected() {
        assertThatThrownBy(() -> insertCart(null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("cart_exactly_one_owner");
    }

    @Test
    void cart_secondCartForSameUser_isRejected() {
        Long userId = newUser();
        insertCart(userId, null);
        assertThatThrownBy(() -> insertCart(userId, null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void cart_duplicateGuestToken_isRejected() {
        String token = newToken();
        insertCart(null, token);
        assertThatThrownBy(() -> insertCart(null, token))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------- cart_item ----------

    @Test
    void cartItem_quantityZero_isRejected() {
        Long cartId = insertCart(null, newToken());
        Long productId = newProduct();
        assertThatThrownBy(() -> insertCartItem(cartId, productId, 0))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("cart_item_quantity_positive");
    }

    @Test
    void cartItem_negativeQuantity_isRejected() {
        Long cartId = insertCart(null, newToken());
        Long productId = newProduct();
        assertThatThrownBy(() -> insertCartItem(cartId, productId, -1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("cart_item_quantity_positive");
    }

    @Test
    void cartItem_sameProductTwiceInOneCart_isRejected() {
        Long cartId = insertCart(null, newToken());
        Long productId = newProduct();
        insertCartItem(cartId, productId, 1);
        assertThatThrownBy(() -> insertCartItem(cartId, productId, 2))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("cart_item_unique_product");
    }

    // ---------- orders ----------

    @Test
    void order_validRow_isAccepted() {
        insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
    }

    @Test
    void order_duplicateIdempotencyKey_isRejected() {
        String key = newKey();
        insertOrder(key, "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
        assertThatThrownBy(() -> insertOrder(key, "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("idempotency_key");
    }

    @Test
    void order_unknownStatus_isRejected() {
        assertThatThrownBy(() -> insertOrder(newKey(), "MAYBE_PAID", "10.00", "5.99", "15.99", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("orders_status_valid");
    }

    @Test
    void order_totalNotSubtotalPlusShipping_isRejected() {
        assertThatThrownBy(() -> insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "99.99", null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("orders_total_consistent");
    }

    @Test
    void order_withBothUserAndGuest_isRejected() {
        Long userId = newUser();
        assertThatThrownBy(() -> insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", userId, newToken()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("orders_not_user_and_guest");
    }

    @Test
    void order_userDeleted_orderSurvivesWithNullUser() {
        Long userId = newUser();
        Long orderId = insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", userId, null);

        jdbc.update("DELETE FROM users WHERE user_id = ?", userId);

        Long remaining = jdbc.queryForObject("SELECT user_id FROM orders WHERE order_id = ?", Long.class, orderId);
        assertThat(remaining).isNull();
    }

    // ---------- order_item ----------

    @Test
    void orderItem_lineTotalNotUnitPriceTimesQuantity_isRejected() {
        Long orderId = insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO order_item (order_id, product_name, unit_price, quantity, line_total) "
                        + "VALUES (?, 'Test', 5.00, 2, 11.00)", orderId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("order_item_line_total_consistent");
    }

    @Test
    void orderItem_quantityZero_isRejected() {
        Long orderId = insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO order_item (order_id, product_name, unit_price, quantity, line_total) "
                        + "VALUES (?, 'Test', 5.00, 0, 0.00)", orderId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("order_item_quantity_positive");
    }

    // ---------- order_status_history ----------

    @Test
    void statusHistory_unknownSource_isRejected() {
        Long orderId = insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO order_status_history (order_id, to_status, source) VALUES (?, 'PENDING_PAYMENT', 'ALIEN')",
                orderId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("order_status_history_source_valid");
    }

    // ---------- payment ----------

    @Test
    void payment_secondPaymentForSameOrder_isRejected() {
        Long orderId = insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
        insertPayment(orderId, "pi_" + UUID.randomUUID());
        assertThatThrownBy(() -> insertPayment(orderId, "pi_" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void payment_duplicatePaymentIntentId_isRejected() {
        String intentId = "pi_" + UUID.randomUUID();
        insertPayment(insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null), intentId);
        Long otherOrder = insertOrder(newKey(), "PENDING_PAYMENT", "10.00", "5.99", "15.99", null, null);
        assertThatThrownBy(() -> insertPayment(otherOrder, intentId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------- processed_event ----------

    @Test
    void processedEvent_sameEventTwiceForSameConsumer_secondInsertIsNoOp() {
        String eventId = "evt_" + UUID.randomUUID();
        assertThat(markProcessed("stripe-webhook", eventId)).isEqualTo(1);
        assertThat(markProcessed("stripe-webhook", eventId)).isZero();
    }

    @Test
    void processedEvent_sameEventForDifferentConsumer_isAccepted() {
        String eventId = "evt_" + UUID.randomUUID();
        assertThat(markProcessed("stripe-webhook", eventId)).isEqualTo(1);
        assertThat(markProcessed("order-payment-status", eventId)).isEqualTo(1);
    }

    // ---------- helpers ----------

    private String newToken() {
        // 64 hex chars, same length as a SHA-256 hash
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "").substring(0, 64);
    }

    private String newKey() {
        return "key-" + UUID.randomUUID();
    }

    private Long newUser() {
        return jdbc.queryForObject(
                "INSERT INTO users (email, password, role) VALUES (?, 'x', 'USER') RETURNING user_id",
                Long.class, UUID.randomUUID() + "@test.local");
    }

    // products need a category and a brand (NOT NULL FKs)
    private Long newProduct() {
        Long categoryId = jdbc.queryForObject(
                "INSERT INTO categories (name) VALUES ('c') RETURNING category_id", Long.class);
        Long brandId = jdbc.queryForObject(
                "INSERT INTO brands (name) VALUES ('b') RETURNING brand_id", Long.class);
        return jdbc.queryForObject(
                "INSERT INTO products (name, price, stock_quantity, category_id, brand_id) "
                        + "VALUES ('p', 9.99, 10, ?, ?) RETURNING product_id",
                Long.class, categoryId, brandId);
    }

    private Long insertCart(Long userId, String guestTokenHash) {
        return jdbc.queryForObject(
                "INSERT INTO cart (user_id, guest_token_hash) VALUES (?, ?) RETURNING cart_id",
                Long.class, userId, guestTokenHash);
    }

    private void insertCartItem(Long cartId, Long productId, int quantity) {
        jdbc.update("INSERT INTO cart_item (cart_id, product_id, quantity) VALUES (?, ?, ?)",
                cartId, productId, quantity);
    }

    // uses the seeded COURIER shipping method; the encrypted columns just get placeholder text here
    private Long insertOrder(String idempotencyKey, String status, String subtotal, String shippingPrice,
                             String total, Long userId, String guestTokenHash) {
        return jdbc.queryForObject(
                "INSERT INTO orders (order_ref, user_id, guest_token_hash, idempotency_key, status, "
                        + "contact_email, contact_phone, first_name, last_name, ship_street, ship_postal_code, "
                        + "ship_city, ship_country, shipping_method_id, shipping_method_name, shipping_price, "
                        + "subtotal, total) "
                        + "VALUES (?, ?, ?, ?, ?, 'e', 'p', 'f', 'l', 's', 'z', 'c', 'EE', "
                        + "(SELECT shipping_method_id FROM shipping_method WHERE code = 'COURIER'), "
                        + "'Courier to your door', ?::numeric, ?::numeric, ?::numeric) RETURNING order_id",
                Long.class, UUID.randomUUID(), userId, guestTokenHash, idempotencyKey, status,
                shippingPrice, subtotal, total);
    }

    private void insertPayment(Long orderId, String paymentIntentId) {
        jdbc.update("INSERT INTO payment (order_id, stripe_payment_intent_id, status, amount) "
                + "VALUES (?, ?, 'requires_payment_method', 15.99)", orderId, paymentIntentId);
    }

    private int markProcessed(String consumer, String eventId) {
        return jdbc.update("INSERT INTO processed_event (consumer, event_id) VALUES (?, ?) "
                + "ON CONFLICT DO NOTHING", consumer, eventId);
    }
}
