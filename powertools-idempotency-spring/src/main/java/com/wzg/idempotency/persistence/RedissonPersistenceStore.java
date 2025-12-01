package com.wzg.idempotency.persistence;

import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Redis implementation of PersistenceStore using Redisson with distributed locks.
 * This implementation uses Redisson's distributed locks to ensure atomicity
 * and prevent race conditions in high-concurrency scenarios.
 * 
 * Requires Redisson to be configured and injected.
 */
public class RedissonPersistenceStore extends BasePersistenceStore {
    private static final Logger LOG = LoggerFactory.getLogger(RedissonPersistenceStore.class);
    
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final String keyPrefix;
    private final long lockWaitTime; // Maximum time to wait for lock acquisition (seconds)
    private final long lockLeaseTime; // Lock lease time (seconds)
    
    /**
     * Creates a new RedissonPersistenceStore with default settings.
     * 
     * @param redissonClient Redisson client instance
     */
    public RedissonPersistenceStore(RedissonClient redissonClient) {
        this(redissonClient, "idempotency:", 10, 30);
    }
    
    /**
     * Creates a new RedissonPersistenceStore with custom settings.
     * 
     * @param redissonClient Redisson client instance
     * @param keyPrefix Prefix for all Redis keys
     * @param lockWaitTime Maximum time to wait for lock acquisition (seconds)
     * @param lockLeaseTime Lock lease time (seconds)
     */
    public RedissonPersistenceStore(RedissonClient redissonClient, String keyPrefix, 
                                     long lockWaitTime, long lockLeaseTime) {
        this.redissonClient = redissonClient;
        this.keyPrefix = keyPrefix;
        this.lockWaitTime = lockWaitTime;
        this.lockLeaseTime = lockLeaseTime;
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public DataRecord getRecord(String idempotencyKey) throws IdempotencyItemNotFoundException {
        String key = keyPrefix + idempotencyKey;
        RBucket<String> bucket = redissonClient.getBucket(key);
        String data = bucket.get();
        if (data == null) {
            throw new IdempotencyItemNotFoundException(idempotencyKey);
        }
        return deserialize(data);
    }

    @Override
    public void putRecord(DataRecord record, Instant now) throws IdempotencyItemAlreadyExistsException {
        String key = keyPrefix + record.getIdempotencyKey();
        String lockKey = key + ":lock";
        RLock lock = redissonClient.getLock(lockKey);
        
        try {
            // Try to acquire lock with timeout
            boolean acquired = lock.tryLock(lockWaitTime, lockLeaseTime, TimeUnit.SECONDS);
            if (!acquired) {
                LOG.warn("Failed to acquire lock for key: {} within {} seconds", key, lockWaitTime);
                throw new IdempotencyItemAlreadyExistsException(
                    "Failed to acquire lock for idempotency key", null, null);
            }
            
            try {
                // Check if record already exists
                RBucket<String> bucket = redissonClient.getBucket(key);
                String existingData = bucket.get();
                
                if (existingData != null) {
                    // Record exists, check if it's expired
                    DataRecord existing = deserialize(existingData);
                    if (!existing.isExpired(now)) {
                        // Record exists and is not expired
                        throw new IdempotencyItemAlreadyExistsException(
                            "Record already exists", null, existing);
                    }
                    // Record exists but is expired, will be overwritten below
                    LOG.debug("Existing record expired, overwriting with new record for key: {}", key);
                }
                
                // Set the new record
                String serialized = serialize(record);
                long ttl = record.getExpiryTimestamp() - now.getEpochSecond();
                
                if (ttl > 0) {
                    bucket.set(serialized, ttl, TimeUnit.SECONDS);
                } else {
                    bucket.set(serialized);
                }
                
                LOG.debug("Successfully saved record for idempotency key: {}", key);
                
            } finally {
                // Always release the lock
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
            
        } catch (IdempotencyItemAlreadyExistsException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.error("Interrupted while waiting for lock on key: {}", key, e);
            throw new IdempotencyItemAlreadyExistsException(
                "Interrupted while acquiring lock", null, null);
        } catch (Exception e) {
            LOG.error("Error while putting record for key: {}", key, e);
            throw new IdempotencyItemAlreadyExistsException(
                "Error while putting record", null, null);
        }
    }

    @Override
    public void updateRecord(DataRecord record) {
        String key = keyPrefix + record.getIdempotencyKey();
        String lockKey = key + ":lock";
        RLock lock = redissonClient.getLock(lockKey);
        
        try {
            // Try to acquire lock with timeout
            boolean acquired = lock.tryLock(lockWaitTime, lockLeaseTime, TimeUnit.SECONDS);
            if (!acquired) {
                LOG.warn("Failed to acquire lock for update on key: {} within {} seconds", key, lockWaitTime);
                // Continue without lock - this is less critical than putRecord
            }
            
            try {
                String serialized = serialize(record);
                RBucket<String> bucket = redissonClient.getBucket(key);
                long ttl = record.getExpiryTimestamp() - Instant.now().getEpochSecond();
                
                if (ttl > 0) {
                    bucket.set(serialized, ttl, TimeUnit.SECONDS);
                } else {
                    bucket.set(serialized);
                }
                
                LOG.debug("Successfully updated record for idempotency key: {}", key);
                
            } finally {
                // Always release the lock
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.error("Interrupted while waiting for lock on key: {}", key, e);
            // Continue without lock - update is less critical
        } catch (Exception e) {
            LOG.error("Error while updating record for key: {}", key, e);
            throw new RuntimeException("Failed to update record", e);
        }
    }

    @Override
    public void deleteRecord(String idempotencyKey) {
        String key = keyPrefix + idempotencyKey;
        String lockKey = key + ":lock";
        RLock lock = redissonClient.getLock(lockKey);
        
        try {
            // Try to acquire lock with timeout
            boolean acquired = lock.tryLock(lockWaitTime, lockLeaseTime, TimeUnit.SECONDS);
            if (!acquired) {
                LOG.warn("Failed to acquire lock for delete on key: {} within {} seconds", key, lockWaitTime);
                // Continue without lock - delete is less critical
            }
            
            try {
                RBucket<String> bucket = redissonClient.getBucket(key);
                bucket.delete();
                LOG.debug("Successfully deleted record for idempotency key: {}", idempotencyKey);
                
            } finally {
                // Always release the lock
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.error("Interrupted while waiting for lock on key: {}", key, e);
            // Continue without lock - delete is less critical
        } catch (Exception e) {
            LOG.error("Error while deleting record for key: {}", key, e);
            throw new RuntimeException("Failed to delete record", e);
        }
    }

    private String serialize(DataRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize DataRecord", e);
        }
    }

    private DataRecord deserialize(String data) {
        try {
            return objectMapper.readValue(data, DataRecord.class);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize DataRecord", e);
        }
    }
}

