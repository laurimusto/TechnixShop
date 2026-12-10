package com.cart;

import com.dto.product.ProductResponseDTO;
import com.exception.InsufficientStockException;
import com.exception.ResourceNotFoundException;
import com.security.TokenHashing;
import com.service.ProductService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CartServiceImpl implements CartService {

    private final CartRepository cartRepository;
    private final ProductService productService;

    public CartServiceImpl(CartRepository cartRepository, ProductService productService) {
        this.cartRepository = cartRepository;
        this.productService = productService;
    }

    // not readOnly anymore: the first GET after login can run the merge, and that writes.
    // readOnly would skip the flush (merge silently lost) or postgres would reject the write
    @Transactional
    @Override
    public CartResult getCart(Long userId, String rawGuestToken) {
        List<String> notices = mergeGuestCart(userId, rawGuestToken);
        Optional<Cart> cartFound = findCart(userId, rawGuestToken);
        if (cartFound.isPresent()) {
            return new CartResult(toCartDto(cartFound.get(), notices), null, isLoggedInWithGuestCookie(userId, rawGuestToken));
        }
        // no cart = empty cart. never create one on GET, bots would fill the table with empty carts
        CartDTO emptyCart = new CartDTO(List.of(), 0, BigDecimal.ZERO, notices);
        // a token with no cart behind it is dead (cleaned up or already merged), tell the controller to clear it
        return new CartResult(emptyCart, null, rawGuestToken != null);
    }

    @Transactional
    @Override
    public CartResult addItem(Long userId, String rawGuestToken, AddItemRequestDTO request) {
        // unknown product = 404 here, instead of a null product in toCartDto or an fk error on commit
        ProductResponseDTO product = findProduct(request.productId());
        List<String> notices = mergeGuestCart(userId, rawGuestToken);
        Optional<Cart> cartFound = findCart(userId, rawGuestToken);
        String newGuestToken = null;
        Cart cart;
        if (cartFound.isPresent()) {
            cart = cartFound.get();
        } else if (userId != null) {
            cart = cartRepository.save(Cart.forUser(userId));
        } else {
            newGuestToken = TokenHashing.generateRawToken();
            cart = cartRepository.save(Cart.forGuest(TokenHashing.sha256(newGuestToken)));
        }
        Optional<CartItem> existingItem = cart.getItems().stream()
                .filter(item -> item.getProductId().equals(request.productId()))
                .findFirst();

        // check what the line ends up with (already in cart + new), not only the request amount
        int resultingQuantity = existingItem.map(CartItem::getQuantity).orElse(0) + request.quantity();
        checkStock(product, resultingQuantity);

        // same product again raises the quantity, a second row would break UNIQUE (cart_id, product_id)
        if (existingItem.isPresent()) {
            existingItem.get().increaseQuantity(request.quantity());
        } else {
            cart.getItems().add(CartItem.of(cart, request.productId(), request.quantity()));
        }
        return new CartResult(toCartDto(cart, notices), newGuestToken, isLoggedInWithGuestCookie(userId, rawGuestToken));
    }

    @Transactional
    @Override
    public CartResult updateQuantity(Long userId, String rawGuestToken, Long productId, int quantity) {
        List<String> notices = mergeGuestCart(userId, rawGuestToken);
        Optional<Cart> foundCart = findCart(userId, rawGuestToken);

        if (foundCart.isEmpty()) throw new ResourceNotFoundException("Cart not found!");

        Optional<CartItem> existingItem = foundCart.get().getItems().stream()
                .filter(item -> item.getProductId().equals(productId))
                .findFirst();
        if (existingItem.isEmpty()) throw new ResourceNotFoundException("Item not found!");
        checkStock(findProduct(productId), quantity);
        existingItem.get().changeQuantity(quantity);

        return new CartResult(toCartDto(foundCart.get(), notices), null, isLoggedInWithGuestCookie(userId, rawGuestToken));

    }

    @Transactional
    @Override
    public CartResult removeItem(Long userId, String rawGuestToken, Long productId) {
        List<String> notices = mergeGuestCart(userId, rawGuestToken);
        Optional<Cart> foundCart = findCart(userId, rawGuestToken);
        if (foundCart.isEmpty()) throw new ResourceNotFoundException("Cart not found!");
        foundCart.get().getItems().removeIf(item -> item.getProductId().equals(productId));

        return new CartResult(toCartDto(foundCart.get(), notices), null, isLoggedInWithGuestCookie(userId, rawGuestToken));
    }

    // jwt + guest cookie = they just logged in and had a guest cart. after this request the cookie is done
    private boolean isLoggedInWithGuestCookie(Long userId, String rawGuestToken) {
        return userId != null && rawGuestToken != null;
    }

    // runs inside the caller's transaction. if anything fails it all rolls back,
    // the guest cart and cookie stay, and the next cart request tries again
    private List<String> mergeGuestCart(Long userId, String rawGuestToken) {
        if (!isLoggedInWithGuestCookie(userId, rawGuestToken)) {
            return List.of();
        }
        // FOR UPDATE: a second tab waits here, then finds the row gone and skips
        Optional<Cart> guestCartFound = cartRepository.findByGuestTokenHashForUpdate(TokenHashing.sha256(rawGuestToken));
        if (guestCartFound.isEmpty()) {
            return List.of();
        }
        Cart guestCart = guestCartFound.get();
        Cart userCart = cartRepository.findByUserId(userId)
                .orElseGet(() -> cartRepository.save(Cart.forUser(userId)));

        List<Long> productIds = guestCart.getItems().stream().map(CartItem::getProductId).toList();
        Map<Long, ProductResponseDTO> products = productsById(productIds);
        List<String> notices = new ArrayList<>();

        for (CartItem guestItem : guestCart.getItems()) {
            ProductResponseDTO product = products.get(guestItem.getProductId());
            Optional<CartItem> userItem = userCart.getItems().stream()
                    .filter(item -> item.getProductId().equals(guestItem.getProductId()))
                    .findFirst();

            // stock 0: drop the line, also the user's own line for it, it can't be bought anyway
            if (product.stockQuantity() <= 0) {
                userItem.ifPresent(item -> userCart.getItems().remove(item));
                notices.add(product.name() + " is out of stock and was removed from your cart");
                continue;
            }
            // clamp, don't fail: login must never break because of the cart
            int quantity = guestItem.getQuantity();
            if (quantity > product.stockQuantity()) {
                quantity = product.stockQuantity();
                notices.add("Only " + quantity + " of " + product.name() + " left, quantity reduced");
            }
            // newest wins: guest cart is the latest thing they did, so its quantity replaces the user's
            if (userItem.isPresent()) {
                userItem.get().changeQuantity(quantity);
            } else {
                userCart.getItems().add(CartItem.of(userCart, guestItem.getProductId(), quantity));
            }
        }
        // cascade + orphanRemoval delete the guest items with it
        cartRepository.delete(guestCart);
        return notices;
    }

    private ProductResponseDTO findProduct(Long productId) {
        return productService.findByIds(List.of(productId)).stream()
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
    }

    // ux only, nothing is reserved. checkout checks stock again with a lock, that's the real oversell guard
    private void checkStock(ProductResponseDTO product, int quantity) {
        if (quantity > product.stockQuantity()) {
            throw new InsufficientStockException("Only " + product.stockQuantity() + " left in stock");
        }
    }

    private Optional<Cart> findCart(Long userId, String rawGuestToken) {
        if (userId != null) {
            return cartRepository.findByUserId(userId);
        } else if (rawGuestToken != null) {
            return cartRepository.findByGuestTokenHash(TokenHashing.sha256(rawGuestToken));
        } else {
            return Optional.empty();
        }

    }

    private CartDTO toCartDto(Cart cart, List<String> notices) {
        List<Long> productIds = cart.getItems().stream().map(CartItem::getProductId).toList();
        Map<Long, ProductResponseDTO> products = productsById(productIds);
        List<CartLineDTO> lines = cart.getItems().stream()
                .map(item -> {
                    ProductResponseDTO product = products.get(item.getProductId());
                    BigDecimal lineTotal = product.price().multiply(BigDecimal.valueOf(item.getQuantity()));
                    // stock can drop while it sits in the cart. flag it, don't clamp: GET must not change data
                    boolean available = item.getQuantity() <= product.stockQuantity();
                    return new CartLineDTO(
                            product.productId(),
                            product.name(),
                            product.imageUrl(),
                            product.price(),
                            item.getQuantity(),
                            lineTotal,
                            product.stockQuantity(),
                            available);
                })
                .toList();

        // copy: notices from the merge can be List.of(), which can't be added to
        List<String> allNotices = new ArrayList<>(notices);
        lines.stream()
                .filter(line -> !line.available())
                .forEach(line -> allNotices.add(stockNotice(line)));

        BigDecimal total = lines.stream()
                .map(CartLineDTO::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        int itemCount = lines.stream()
                .mapToInt(CartLineDTO::quantity)
                .sum();

        return new CartDTO(lines, itemCount, total, allNotices);
    }

    private String stockNotice(CartLineDTO line) {
        if (line.stockQuantity() <= 0) {
            return line.name() + " is out of stock";
        }
        return "Only " + line.stockQuantity() + " of " + line.name() + " left";
    }

    // one query for all products in the cart, then look each line up by id
    private Map<Long, ProductResponseDTO> productsById(List<Long> productIds) {
        return productService.findByIds(productIds).stream()
                .collect(Collectors.toMap(ProductResponseDTO::productId, Function.identity()));
    }

}
