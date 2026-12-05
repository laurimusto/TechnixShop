package com.cart;

// userId = logged in user from the jwt, null for a guest.
// rawGuestToken = value of the cart_token cookie, null if there is none.
// jwt wins: if both are set, the guest cart is merged into the user cart first.
public interface CartService {

    // never creates a cart, a GET must not change anything (except the merge)
    CartResult getCart(Long userId, String rawGuestToken);

    // creates the cart (and a new guest token) if there is none yet
    CartResult addItem(Long userId, String rawGuestToken, AddItemRequestDTO request);

    CartResult updateQuantity(Long userId, String rawGuestToken, Long productId, int quantity);

    CartResult removeItem(Long userId, String rawGuestToken, Long productId);
}
