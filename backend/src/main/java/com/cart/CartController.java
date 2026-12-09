package com.cart;

import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.Duration;

@RestController
@RequestMapping("/cart")
public class CartController {

    private static final String CART_COOKIE = "cartToken";
    private static final Duration CART_COOKIE_AGE = Duration.ofDays(30);

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping
    public ResponseEntity<CartDTO> getCart(Principal principal,
                                           @CookieValue(value = CART_COOKIE, required = false) String rawGuestToken) {
        return toResponse(cartService.getCart(userId(principal), rawGuestToken));
    }

    @PostMapping("/items")
    public ResponseEntity<CartDTO> addItem(Principal principal,
                                           @CookieValue(value = CART_COOKIE, required = false) String rawGuestToken,
                                           @RequestBody @Valid AddItemRequestDTO request) {
        return toResponse(cartService.addItem(userId(principal), rawGuestToken, request));
    }

    @PatchMapping("/items/{productId}")
    public ResponseEntity<CartDTO> updateQuantity(Principal principal,
                                                  @CookieValue(value = CART_COOKIE, required = false) String rawGuestToken,
                                                  @PathVariable Long productId,
                                                  @RequestBody @Valid UpdateQuantityRequestDTO request) {
        return toResponse(cartService.updateQuantity(userId(principal), rawGuestToken, productId, request.quantity()));
    }

    @DeleteMapping("/items/{productId}")
    public ResponseEntity<CartDTO> removeItem(Principal principal,
                                              @CookieValue(value = CART_COOKIE, required = false) String rawGuestToken,
                                              @PathVariable Long productId) {
        return toResponse(cartService.removeItem(userId(principal), rawGuestToken, productId));
    }

    // Principal, not @AuthenticationPrincipal String: on a permitAll route a guest is "anonymousUser",
    // which would crash Long.valueOf. Principal is null for guests
    private Long userId(Principal principal) {
        return principal == null ? null : Long.valueOf(principal.getName());
    }

    // the service doesn't know about http, it only says "new token" or "clear token". the cookie is set here
    private ResponseEntity<CartDTO> toResponse(CartResult result) {
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (result.newGuestToken() != null) {
            response.header(HttpHeaders.SET_COOKIE, buildCartCookie(result.newGuestToken(), CART_COOKIE_AGE).toString());
        } else if (result.clearGuestToken()) {
            response.header(HttpHeaders.SET_COOKIE, buildCartCookie("", Duration.ZERO).toString());
        }
        return response.body(result.cart());
    }

    // httpOnly: js can't read the token, so an xss bug can't steal someone's cart.
    // lax, not strict: someone coming from a google link still sees their cart (safe because GET never changes state).
    // path "/": checkout needs the guest token too, not only /cart
    private ResponseCookie buildCartCookie(String value, Duration maxAge) {
        return ResponseCookie.from(CART_COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
