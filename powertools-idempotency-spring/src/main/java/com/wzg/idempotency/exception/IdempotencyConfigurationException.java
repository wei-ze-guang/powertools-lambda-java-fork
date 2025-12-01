package com.wzg.idempotency.exception;

/**
 * Exception thrown when Idempotency is not well configured.
 */
public class IdempotencyConfigurationException extends RuntimeException {
    private static final long serialVersionUID = 560587720373305487L;

    public IdempotencyConfigurationException(String message) {
        super(message);
    }
}
