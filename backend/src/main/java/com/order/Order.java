package com.order;

import com.security.EncryptedStringConverter;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// @Getter: reading is fine for everyone. No @Setter on purpose: status/totals must only change
//          through methods with rules (state machine later), not via setStatus() from anywhere.
// @NoArgsConstructor(PROTECTED): Hibernate needs an empty constructor to build the object from a DB row;
//          protected so our own code can't create a half-empty Order with `new Order()`.
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
// @Table sets the TABLE name. ORDER is a reserved SQL word (ORDER BY), so V8 calls the table "orders".
// (Note: @Entity(name = "orders") would rename the ENTITY used in JPQL queries, not the table. Wrong tool.)
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long orderId;

    // Public id for URLs, emails and Stripe metadata. Random, so it can't be guessed.
    private UUID orderRef;

    // Plain Long, NOT @ManyToOne User: User lives in another module (P1 auth). Phone number, not house key.
    // Nullable (wrapper Long): guest orders have no user, and ON DELETE SET NULL when an account is deleted.
    private Long userId;

    // SHA-256 of the guest cookie token. Lets a guest open their confirmation page. NULL for logged-in users.
    private String guestTokenHash;

    // Same checkout request sent twice (double click, retry) -> same key -> UNIQUE blocks the 2nd order.
    private String idempotencyKey;

    // STRING stores "PENDING_PAYMENT" as text. Default ORDINAL would store 0,1,2... and break
    // silently if someone reorders the enum. Also must be STRING to satisfy the V8 CHECK.
    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    // --- Contact + shipping address. Personal data -> encrypted at rest in step 3 (AttributeConverter).
    // That's why they're TEXT in the DB: ciphertext is longer than the plain value.
    @Convert(converter = EncryptedStringConverter.class)
    private String contactEmail;

    @Convert(converter = EncryptedStringConverter.class)
    private String contactPhone;

    @Convert(converter = EncryptedStringConverter.class)
    private String firstName;

    @Convert(converter = EncryptedStringConverter.class)
    private String lastName;

    @Convert(converter = EncryptedStringConverter.class)
    private String shipStreet;

    @Convert(converter = EncryptedStringConverter.class)
    private String shipPostalCode;

    @Convert(converter = EncryptedStringConverter.class)
    private String shipCity;

    // CHAR(2) in DB (e.g. "EE"). Without @JdbcTypeCode, Hibernate expects VARCHAR and `validate` fails
    // (same bpchar error we had in Payment.currency).
    @JdbcTypeCode(SqlTypes.CHAR)
    private String shipCountry;

    // Plain Long, not @ManyToOne ShippingMethod: it lives in com.checkout (other module).
    private Long shippingMethodId;

    // SNAPSHOTS: copied at checkout time. If the shop later renames the method or changes its price,
    // old orders must still show what the customer actually paid.
    private String shippingMethodName;
    private BigDecimal shippingPrice;

    // Money = BigDecimal (NUMERIC(12,2)). Never double: 0.1 + 0.2 != 0.3 in floating point.
    // Computed server-side. DB CHECK total = subtotal + shipping_price is the backstop.
    private BigDecimal subtotal;
    private BigDecimal total;

    @JdbcTypeCode(SqlTypes.CHAR) // CHAR(3), "EUR"
    private String currency;

    // NULL until the order ships (simulated).
    private String trackingNumber;

    // Optimistic lock. Every UPDATE does "... WHERE order_id = ? AND version = ?" and bumps version.
    // If two things change the same order at once (user cancels while payment webhook arrives),
    // the second one hits 0 rows -> OptimisticLockException instead of silently overwriting.
    // Primitive long: column is NOT NULL.
    @Version
    private long version;

    private Instant createdAt; // TIMESTAMPTZ -> Instant (a point in time, UTC, no timezone confusion)
    private Instant updatedAt;

    // --- Relations (same module, same aggregate -> object references are OK here) ---

    // The order's lines. NOT a column: Hibernate fills it by querying order_item WHERE order_id = this.orderId.
    // mappedBy = "order" -> "the FK is managed by the field called `order` in OrderItem".
    // cascade ALL      -> save/delete the Order and its items go with it (items never exist alone).
    // orphanRemoval    -> remove an item from this list = DELETE that row.
    // = new ArrayList<>() -> never null, so order.getItems().add(...) can't NPE.
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OrderItem> items = new ArrayList<>();

    // Status timeline. Append-only audit log:
    // cascade PERSIST/MERGE only -> new history rows are saved together with the order,
    // but no orphanRemoval: history rows must never be deleted by removing them from a list.
    @OneToMany(mappedBy = "order", cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    private List<OrderStatusHistory> history = new ArrayList<>();
}
