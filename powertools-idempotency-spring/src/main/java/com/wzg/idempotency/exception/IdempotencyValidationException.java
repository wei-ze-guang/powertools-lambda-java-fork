package com.wzg.idempotency.exception;

/**
 * Exception thrown when payload validation fails (payload changed between calls with same idempotency key).
 */
public class IdempotencyValidationException extends RuntimeException {
    private static final long serialVersionUID = -4218652810664634761L;

    public IdempotencyValidationException() {
        super();
    }

    public IdempotencyValidationException(String message) {
        super(message);
    }
}
