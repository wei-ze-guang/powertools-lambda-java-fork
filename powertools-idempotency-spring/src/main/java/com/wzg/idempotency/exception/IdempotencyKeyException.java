package com.wzg.idempotency.exception;

/**
 * Exception thrown when idempotency key could not be found or extracted.
 */
public class IdempotencyKeyException extends RuntimeException {
    private static final long serialVersionUID = -8514965705001281773L;

    public IdempotencyKeyException(String message) {
        super(message);
    }
}
