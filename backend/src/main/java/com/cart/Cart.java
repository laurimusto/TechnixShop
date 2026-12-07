package com.cart;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "cart")
public class Cart {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long cartId;

    private Long userId;

    private String guestTokenHash;

    // hibernate fills these in, otherwise it inserts null and the db default never runs
    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;


    @OneToMany(mappedBy = "cart", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CartItem> items = new ArrayList<>();

    // no setters: a cart gets exactly one owner when it's created and it never changes
    public static Cart forUser(Long userId) {
        Cart cart = new Cart();
        cart.userId = userId;
        return cart;
    }

    public static Cart forGuest(String guestTokenHash) {
        Cart cart = new Cart();
        cart.guestTokenHash = guestTokenHash;
        return cart;
    }
}
