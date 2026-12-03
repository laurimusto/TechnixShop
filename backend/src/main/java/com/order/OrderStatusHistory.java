package com.order;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

// One row per status change: "PENDING_PAYMENT -> PAYMENT_SUCCESSFUL, by PAYMENT, at 14:02".
// Shown as the timeline on the order detail page. Rows are only ever inserted, never updated/deleted.
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "order_status_history")
public class OrderStatusHistory {

    // Own PK (history_id), NOT order_id: one order has MANY history rows, so order_id can't be unique.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long historyId;

    // Same pattern as OrderItem: this table has the FK -> @ManyToOne, LAZY, NOT NULL.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;

    // NULL on the very first row (the order was just created, there was no previous status).
    @Enumerated(EnumType.STRING)
    private OrderStatus fromStatus;

    @Enumerated(EnumType.STRING)
    private OrderStatus toStatus;

    // Who caused it: USER / PAYMENT / SYSTEM.
    @Enumerated(EnumType.STRING)
    private StatusChangeSource source;

    // Optional detail, e.g. Stripe decline code "card_declined".
    private String note;

    private Instant changedAt;
}
