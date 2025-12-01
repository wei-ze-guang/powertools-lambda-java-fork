package com.wzg.idempotency.persistence;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Data Class for idempotency records. This is the item that will be stored in the persistence layer.
 */
public class DataRecord {
    private final String idempotencyKey;
    private final String status;
    private final long expiryTimestamp;
    private final String responseData;
    private final String payloadHash;
    private final OptionalLong inProgressExpiryTimestamp;

    @JsonCreator
    public DataRecord(
            @JsonProperty("idempotencyKey") String idempotencyKey,
            @JsonProperty("status") String status,
            @JsonProperty("expiryTimestamp") long expiryTimestamp,
            @JsonProperty("responseData") String responseData,
            @JsonProperty("payloadHash") String payloadHash,
            @JsonProperty("inProgressExpiryTimestamp") Long inProgressExpiryTimestamp) {
        this.idempotencyKey = idempotencyKey;
        this.status = status;
        this.expiryTimestamp = expiryTimestamp;
        this.responseData = responseData;
        this.payloadHash = payloadHash;
        this.inProgressExpiryTimestamp = inProgressExpiryTimestamp != null 
                ? OptionalLong.of(inProgressExpiryTimestamp) 
                : OptionalLong.empty();
    }

    public DataRecord(String idempotencyKey, Status status, long expiryTimestamp, String responseData,
            String payloadHash) {
        this.idempotencyKey = idempotencyKey;
        this.status = status.toString();
        this.expiryTimestamp = expiryTimestamp;
        this.responseData = responseData;
        this.payloadHash = payloadHash;
        this.inProgressExpiryTimestamp = OptionalLong.empty();
    }

    public DataRecord(String idempotencyKey, Status status, long expiryTimestamp, String responseData,
            String payloadHash, OptionalLong inProgressExpiryTimestamp) {
        this.idempotencyKey = idempotencyKey;
        this.status = status.toString();
        this.expiryTimestamp = expiryTimestamp;
        this.responseData = responseData;
        this.payloadHash = payloadHash;
        this.inProgressExpiryTimestamp = inProgressExpiryTimestamp != null 
                ? inProgressExpiryTimestamp 
                : OptionalLong.empty();
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public boolean isExpired(Instant now) {
        return expiryTimestamp != 0 && now.isAfter(Instant.ofEpochSecond(expiryTimestamp));
    }

    public Status getStatus() {
        Instant now = Instant.now();
        if (isExpired(now)) {
            return Status.EXPIRED;
        } else {
            return Status.valueOf(status);
        }
    }

    public long getExpiryTimestamp() {
        return expiryTimestamp;
    }

    @JsonProperty("inProgressExpiryTimestamp")
    public Long getInProgressExpiryTimestampAsLong() {
        return inProgressExpiryTimestamp.isPresent() ? inProgressExpiryTimestamp.getAsLong() : null;
    }

    @JsonIgnore
    public OptionalLong getInProgressExpiryTimestamp() {
        return inProgressExpiryTimestamp;
    }

    public String getResponseData() {
        return responseData;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        DataRecord record = (DataRecord) o;
        return expiryTimestamp == record.expiryTimestamp
                && idempotencyKey.equals(record.idempotencyKey)
                && status.equals(record.status)
                && Objects.equals(responseData, record.responseData)
                && Objects.equals(payloadHash, record.payloadHash);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idempotencyKey, status, expiryTimestamp, responseData, payloadHash);
    }

    @Override
    public String toString() {
        return "DataRecord{" +
                "idempotencyKey='" + idempotencyKey + '\'' +
                ", status='" + status + '\'' +
                ", expiryTimestamp=" + expiryTimestamp +
                ", payloadHash='" + payloadHash + '\'' +
                '}';
    }

    public enum Status {
        INPROGRESS("INPROGRESS"), COMPLETED("COMPLETED"), EXPIRED("EXPIRED");

        private final String status;

        Status(String status) {
            this.status = status;
        }

        public String toString() {
            return status;
        }
    }
}
