package com.cart;

// what the service gives back to the controller. the service knows nothing about http,
// so it only says what should happen to the cookie and the controller does it.
// newGuestToken: raw token of a guest cart just created -> set the cookie (null = leave it)
// clearGuestToken: guest cart was merged into the user cart -> delete the cookie
public record CartResult(
        CartDTO cart,
        String newGuestToken,
        boolean clearGuestToken) {
}
