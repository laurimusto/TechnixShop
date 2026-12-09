package com.cart;

import com.exception.CartQuantityLimitException;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "cart_item")
public class CartItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long cartItemId;


    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "cart_id")
    private Cart cart;

    private Long productId;

    private int quantity;

    @CreationTimestamp
    private Instant addedAt;

    public static CartItem of(Cart cart, Long productId, int quantity){
        CartItem cartItem = new CartItem();
        cartItem.cart = cart;
        cartItem.productId = productId;
        cartItem.quantity = quantity;
        return cartItem;
    }

    public void increaseQuantity(int amount) {
        if((quantity + amount) > 99) {
            throw new CartQuantityLimitException("Maximum quantity is 99");
        }
        quantity = quantity + amount;
    }

    public void changeQuantity(int amount) {
        if (amount < 1 || amount > 99) {
            throw new CartQuantityLimitException("Maximum quantity is 99 and minimum is 1");
        }
        quantity = amount;
    }
}
