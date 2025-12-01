package com.wzg.idempotency.exception;

/**
 * Exception thrown when persistent state changes between put and get requests.
 */
public class IdempotencyInconsistentStateException extends RuntimeException {
    private static final long serialVersionUID = -4293951999802300672L;

    public IdempotencyInconsistentStateException(String msg, Exception e) {
        super(msg, e);
    }

    public IdempotencyInconsistentStateException(String msg) {
        super(msg);
    }
}
