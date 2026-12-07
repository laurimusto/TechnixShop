package com.exception;

public class CartQuantityLimitException extends RuntimeException {
    public CartQuantityLimitException(String message) {
        super(message);
    }
}
