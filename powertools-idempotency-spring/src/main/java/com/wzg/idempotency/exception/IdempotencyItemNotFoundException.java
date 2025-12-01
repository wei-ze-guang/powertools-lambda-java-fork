package com.wzg.idempotency.exception;

/**
 * Exception thrown when the item was not found in the persistence store.
 */
public class IdempotencyItemNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 4818288566747993032L;

    public IdempotencyItemNotFoundException(String idempotencyKey) {
        super("Item with idempotency key " + idempotencyKey + " not found");
    }
}
