package com.wzg.idempotency.exception;

import java.util.Optional;
import com.wzg.idempotency.persistence.DataRecord;

/**
 * Exception thrown when trying to store an item which already exists.
 */
public class IdempotencyItemAlreadyExistsException extends RuntimeException {
    private static final long serialVersionUID = 9027152772149436500L;
    private transient Optional<DataRecord> dr = Optional.empty();

    public IdempotencyItemAlreadyExistsException() {
        super();
    }

    public IdempotencyItemAlreadyExistsException(String msg, Throwable e) {
        super(msg, e);
    }

    public IdempotencyItemAlreadyExistsException(String msg, Throwable e, DataRecord dr) {
        super(msg, e);
        this.dr = Optional.ofNullable(dr);
    }

    public Optional<DataRecord> getDataRecord() {
        return dr;
    }
}
