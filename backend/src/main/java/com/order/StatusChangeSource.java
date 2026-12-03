package com.order;

// WHO caused a status change. Matches CHECK `order_status_history_source_valid` in V8.
//   USER    = the customer did it (e.g. cancel)
//   PAYMENT = came from the payment-status message on RabbitMQ (Stripe webhook -> payment module -> queue)
//   SYSTEM  = a scheduled job (e.g. expiring unpaid orders) or the simulated shipping
public enum StatusChangeSource {
    USER,
    PAYMENT,
    SYSTEM
}
