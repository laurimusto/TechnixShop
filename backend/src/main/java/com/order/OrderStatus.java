package com.order;

// The 9 statuses an order can have. Must match the CHECK constraint `orders_status_valid` in V8 exactly
// (same spelling), because @Enumerated(STRING) stores the enum NAME as text.
// This file only LISTS the statuses. Which transitions are legal (PENDING_PAYMENT -> PAYMENT_SUCCESSFUL, ...)
// is the order state machine, written later (step 7/8).
public enum OrderStatus {
    PENDING_PAYMENT,
    PAYMENT_SUCCESSFUL,
    PAYMENT_FAILED,
    PROCESSING,
    SHIPPED,
    DELIVERED,
    CANCELLED,
    REFUND_PENDING,
    REFUNDED
}
