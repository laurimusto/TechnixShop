package com.integration;

import com.entity.User;
import com.enums.Role;
import com.order.Order;
import com.payment.Payment;
import com.repository.UserRepository;
import com.security.FieldCipher;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// proves encryption at rest for real: jpa entity has plaintext, the db column has "v1:..." ciphertext.
// raw columns are read with JdbcTemplate on purpose, it skips the converter and sees what psql would see.
//
// Order and Payment have no setters or factory yet (checkout comes later), so for them the row is written
// with JdbcTemplate + cipher, and the test checks that hibernate decrypts it on load.
// the write path for orders gets tested again when checkout exists.
class EncryptionAtRestIntegrationTest extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private FieldCipher cipher;

    @Test
    void user_addressAndPhone_areCiphertextInDb_andPlaintextInEntity() {
        User user = new User();
        user.setEmail(UUID.randomUUID() + "@test.local");
        user.setPassword("x");
        user.setRole(Role.USER);
        user.setPhone("+372 5555 1234");
        user.setStreet("Õismäe tee 5");
        user.setPostalCode("13511");
        user.setCity("Tallinn");
        Long id = userRepository.save(user).getUserId();

        // what psql shows
        Map<String, Object> raw = jdbc.queryForMap(
                "SELECT phone, street, postal_code, city FROM users WHERE user_id = ?", id);
        assertThat(raw.values()).allSatisfy(value -> assertThat((String) value).startsWith("v1:"));
        assertThat(raw.get("city").toString()).doesNotContain("Tallinn");
        assertThat(raw.get("phone").toString()).doesNotContain("5555");

        // what the app sees
        User loaded = userRepository.findById(id).orElseThrow();
        assertThat(loaded.getPhone()).isEqualTo("+372 5555 1234");
        assertThat(loaded.getStreet()).isEqualTo("Õismäe tee 5");
        assertThat(loaded.getPostalCode()).isEqualTo("13511");
        assertThat(loaded.getCity()).isEqualTo("Tallinn");
    }

    @Test
    void user_withoutAddress_staysNullInDb() {
        User user = new User();
        user.setEmail(UUID.randomUUID() + "@test.local");
        user.setPassword("x");
        user.setRole(Role.USER);
        Long id = userRepository.save(user).getUserId();

        // null must stay real NULL, not an encrypted "null"
        assertThat(jdbc.queryForObject("SELECT city FROM users WHERE user_id = ?", String.class, id)).isNull();
    }

    @Test
    void order_encryptedColumns_areDecryptedOnLoad() {
        Long orderId = insertOrder(cipher.encrypt("Tallinn"));

        Order order = entityManager.find(Order.class, orderId);

        assertThat(order.getShipCity()).isEqualTo("Tallinn");
        assertThat(order.getFirstName()).isEqualTo("Mari");
        assertThat(order.getContactEmail()).isEqualTo("mari@test.local");
    }

    @Test
    void order_plaintextInEncryptedColumn_failsLoudly() {
        // proves @Convert is really on the field: plaintext is never handed back like it was decrypted
        Long orderId = insertOrder("Tallinn");

        assertThatThrownBy(() -> entityManager.find(Order.class, orderId))
                .rootCause()
                .hasMessageContaining("no v1 in prefix");
    }

    @Test
    void payment_cardFields_areDecryptedOnLoad() {
        Long orderId = insertOrder(cipher.encrypt("Tallinn"));
        Long paymentId = jdbc.queryForObject(
                "INSERT INTO payment (order_id, stripe_payment_intent_id, status, amount, card_brand, card_last4) "
                        + "VALUES (?, ?, 'succeeded', 15.99, ?, ?) RETURNING payment_id",
                Long.class, orderId, "pi_" + UUID.randomUUID(), cipher.encrypt("visa"), cipher.encrypt("4242"));

        Payment payment = entityManager.find(Payment.class, paymentId);

        assertThat(payment.getCardBrand()).isEqualTo("visa");
        assertThat(payment.getCardLast4()).isEqualTo("4242");
    }

    // shipCity is a parameter so one test can put plaintext there. other encrypted columns always get ciphertext
    private Long insertOrder(String shipCity) {
        return jdbc.queryForObject(
                "INSERT INTO orders (order_ref, idempotency_key, guest_token_hash, status, "
                        + "contact_email, contact_phone, first_name, last_name, ship_street, ship_postal_code, "
                        + "ship_city, ship_country, shipping_method_id, shipping_method_name, shipping_price, "
                        + "subtotal, total) "
                        + "VALUES (?, ?, ?, 'PENDING_PAYMENT', ?, ?, ?, ?, ?, ?, ?, 'EE', "
                        + "(SELECT shipping_method_id FROM shipping_method WHERE code = 'COURIER'), "
                        + "'Courier to your door', 5.99, 10.00, 15.99) RETURNING order_id",
                Long.class, UUID.randomUUID(), "key-" + UUID.randomUUID(), guestToken(),
                cipher.encrypt("mari@test.local"), cipher.encrypt("+372 5555 1234"),
                cipher.encrypt("Mari"), cipher.encrypt("Maasikas"), cipher.encrypt("Õismäe tee 5"),
                cipher.encrypt("13511"), shipCity);
    }

    // guest order (no user_id), so it needs a 64 char token hash
    private String guestToken() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "").substring(0, 64);
    }
}
