package com.wzg.idempotency.exception;

/**
 * Exception thrown when a technical error occurred with the persistence layer.
 */
public class IdempotencyPersistenceLayerException extends RuntimeException {
    private static final long serialVersionUID = 6781832947434168547L;

    public IdempotencyPersistenceLayerException(String msg, Exception e) {
        super(msg, e);
    }
}
