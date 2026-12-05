package com.cart;

import java.math.BigDecimal;
import java.util.List;

// notices = what the server changed on its own, e.g. "only 3 left, quantity reduced"
public record CartDTO(
        List<CartLineDTO> lines,
        int itemCount,
        BigDecimal total,
        List<String> notices) {
}
