package com.cart;

import com.dto.product.ProductResponseDTO;
import com.exception.InsufficientStockException;
import com.exception.ResourceNotFoundException;
import com.security.TokenHashing;
import com.service.ProductService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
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

    // readOnly: items are lazy, so they load inside this transaction. nothing changes, so no dirty check at the end
    @Transactional(readOnly = true)
    @Override
    public CartResult getCart(Long userId, String rawGuestToken) {
        Optional<Cart> cartFound = findCart(userId, rawGuestToken);
        if (cartFound.isPresent()) {
            return new CartResult(toCartDto(cartFound.get()), null, false);
        }
        // no cart = empty cart. never create one on GET, bots would fill the table with empty carts
        CartDTO emptyCart = new CartDTO(List.of(), 0, BigDecimal.ZERO, List.of());
        // guest sent a token but the cart is gone (cleaned up), so the cookie is dead, tell the controller to clear it
        boolean deadGuestToken = userId == null && rawGuestToken != null;
        return new CartResult(emptyCart, null, deadGuestToken);
    }

    @Transactional
    @Override
    public CartResult addItem(Long userId, String rawGuestToken, AddItemRequestDTO request) {
        // unknown product = 404 here, instead of a null product in toCartDto or an fk error on commit
        ProductResponseDTO product = findProduct(request.productId());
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
        return new CartResult(toCartDto(cart), newGuestToken, false);
    }

    @Transactional
    @Override
    public CartResult updateQuantity(Long userId, String rawGuestToken, Long productId, int quantity) {
        Optional<Cart> foundCart = findCart(userId, rawGuestToken);

        if (foundCart.isEmpty()) throw new ResourceNotFoundException("Cart not found!");

        Optional<CartItem> existingItem = foundCart.get().getItems().stream()
                .filter(item -> item.getProductId().equals(productId))
                .findFirst();
        if (existingItem.isEmpty()) throw new ResourceNotFoundException("Item not found!");
        checkStock(findProduct(productId), quantity);
        existingItem.get().changeQuantity(quantity);

        return new CartResult(toCartDto(foundCart.get()), null, false);

    }

    @Transactional
    @Override
    public CartResult removeItem(Long userId, String rawGuestToken, Long productId) {
        Optional<Cart> foundCart = findCart(userId, rawGuestToken);
        if (foundCart.isEmpty()) throw new ResourceNotFoundException("Cart not found!");
        foundCart.get().getItems().removeIf(item -> item.getProductId().equals(productId));

        return new CartResult(toCartDto(foundCart.get()), null, false);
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

    private CartDTO toCartDto(Cart cart) {
        List<Long> productIds = cart.getItems().stream().map(CartItem::getProductId).toList();
        Map<Long, ProductResponseDTO> products = productsById(productIds);
        List<CartLineDTO> lines = cart.getItems().stream()
                .map(item -> {
                    ProductResponseDTO product = products.get(item.getProductId());
                    BigDecimal lineTotal = product.price().multiply(BigDecimal.valueOf(item.getQuantity()));
                    return new CartLineDTO(
                            product.productId(),
                            product.name(),
                            product.imageUrl(),
                            product.price(),
                            item.getQuantity(),
                            lineTotal,
                            product.stockQuantity());
                })
                .toList();

        BigDecimal total = lines.stream()
                .map(CartLineDTO::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        int itemCount = lines.stream()
                .mapToInt(CartLineDTO::quantity)
                .sum();

        return new CartDTO(lines, itemCount, total, List.of());


    }

    // one query for all products in the cart, then look each line up by id
    private Map<Long, ProductResponseDTO> productsById(List<Long> productIds) {
        return productService.findByIds(productIds).stream()
                .collect(Collectors.toMap(ProductResponseDTO::productId, Function.identity()));
    }

}
