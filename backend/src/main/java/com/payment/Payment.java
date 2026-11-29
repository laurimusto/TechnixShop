package com.checkout;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "payment")
@Entity
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long paymentId;

    private Long orderId;

    private String stripePaymentIntentId;

    private String status;

    private BigDecimal amount;
    @JdbcTypeCode(SqlTypes.CHAR)
    private String currency;

    private String cardBrand;

    private String cardLast4;

    private String failureCode;

    private String stripeRefundId;

    private String refundStatus;

    private Instant createdAt;

    private Instant updatedAt;



}
