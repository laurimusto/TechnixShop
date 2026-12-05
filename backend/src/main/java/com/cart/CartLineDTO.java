package com.cart;

import java.math.BigDecimal;

// one row in the cart. unitPrice is always the current product price, read on the server
public record CartLineDTO(
        Long productId,
        String name,
        String imageUrl,
        BigDecimal unitPrice,
        int quantity,
        BigDecimal lineTotal,
        int stockQuantity) {
}
