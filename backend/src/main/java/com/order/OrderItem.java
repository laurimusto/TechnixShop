package com.order;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

// One line of an order: "2 x Laptop X at 999.00 = 1998.00".
// Prices are SNAPSHOTS copied at checkout, never looked up live from products.
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "order_item")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long orderItemId;

    // This table HAS the FK column (order_id) -> this side gets @ManyToOne. Many items -> one order.
    // @JoinColumn(name = "order_id") -> "use the EXISTING column order_id" (it doesn't create a column).
    // LAZY     -> don't load the whole Order every time we load an item; load it only if getOrder() is used.
    //             (Default for @ManyToOne is EAGER = extra queries you didn't ask for.)
    // optional = false -> matches NOT NULL: an item without an order can't exist.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;

    // Plain Long, not @ManyToOne Product: Product is the P1 catalog module.
    // Nullable: if the product is deleted later, DB sets this to NULL (ON DELETE SET NULL),
    // and the snapshot fields below still show what was bought.
    private Long productId;

    private String productName;      // snapshot
    private BigDecimal unitPrice;    // snapshot, VAT included
    private int quantity;            // primitive: NOT NULL; CHECK quantity > 0
    private BigDecimal lineTotal;    // unitPrice * quantity, DB CHECK enforces it
}
