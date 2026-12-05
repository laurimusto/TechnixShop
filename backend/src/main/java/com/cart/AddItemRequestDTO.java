package com.cart;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

// no price field on purpose, the server reads the price from products
public record AddItemRequestDTO(
        @NotNull(message = "Product is required")
        Long productId,
        @NotNull(message = "Quantity is required")
        @Min(value = 1, message = "Quantity must be at least 1")
        @Max(value = 99, message = "Quantity can't be more than 99")
        Integer quantity) {
}
