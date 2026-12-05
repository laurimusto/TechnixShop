package com.cart;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

// 0 is not allowed here, removing a line is DELETE
public record UpdateQuantityRequestDTO(
        @NotNull(message = "Quantity is required")
        @Min(value = 1, message = "Quantity must be at least 1")
        @Max(value = 99, message = "Quantity can't be more than 99")
        Integer quantity) {
}
