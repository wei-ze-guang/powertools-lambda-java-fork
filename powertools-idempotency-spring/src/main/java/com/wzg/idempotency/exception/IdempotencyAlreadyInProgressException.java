package com.wzg.idempotency.exception;

/**
 * Exception thrown when the same payload is sent while the previous one was not yet fully stored.
 */
public class IdempotencyAlreadyInProgressException extends RuntimeException {
    private static final long serialVersionUID = 7229475093418832265L;

    public IdempotencyAlreadyInProgressException(String msg) {
        super(msg);
    }
}
