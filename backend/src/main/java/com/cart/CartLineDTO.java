package com.cart;

import java.math.BigDecimal;

// one row in the cart. unitPrice is always the current product price, read on the server
// available = false when stock dropped below the quantity after it was added, frontend greys it out
public record CartLineDTO(
        Long productId,
        String name,
        String imageUrl,
        BigDecimal unitPrice,
        int quantity,
        BigDecimal lineTotal,
        int stockQuantity,
        boolean available) {
}
