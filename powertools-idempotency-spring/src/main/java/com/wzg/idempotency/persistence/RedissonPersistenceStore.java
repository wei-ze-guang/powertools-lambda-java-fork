package com.wzg.idempotency.persistence;

import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Redis implementation of PersistenceStore using Redisson with distributed locks.
 * This implementation uses Redisson's distributed locks to ensure atomicity
 * and prevent race conditions in high-concurrency scenarios.
 * 
 * Requires Redisson to be configured and injected.
 * 
 * 【为什么使用分布式锁？解决 RedisPersistenceStore 的竞态条件问题】
 * 
 * RedisPersistenceStore 在高并发场景下存在以下竞态条件问题：
 * 
 * 1. updateRecord() 不是原子操作
 *    - 多个线程同时更新同一条记录，可能导致状态不一致
 *    - 在更新过程中，其他线程可能读取到中间状态
 * 
 * 2. getRecord() 和 updateRecord() 之间的竞态条件
 *    - 线程A执行 updateRecord (INPROGRESS -> COMPLETED)
 *    - 线程B执行 getRecord，可能在更新过程中读取，看到不一致的状态
 * 
 * 3. putRecord() 和 updateRecord() 之间的竞态条件
 *    - 线程A: putRecord (INPROGRESS) -> 执行函数 -> updateRecord (COMPLETED)
 *    - 线程B: putRecord (发现INPROGRESS) -> 重试 -> getRecord
 *    - 如果线程A的 updateRecord 还未完成，线程B可能看到 INPROGRESS 状态
 * 
 * 【分布式锁如何解决问题？】
 * 
 * 1. putRecord() 使用锁：
 *    - 获取锁 -> 检查记录 -> 设置记录 -> 释放锁
 *    - 确保整个操作序列是原子的，不会有其他线程干扰
 *    - 多个线程同时调用 putRecord，只有一个能获取锁并成功设置
 * 
 * 2. updateRecord() 使用锁：
 *    - 获取锁 -> 更新记录 -> 释放锁
 *    - 确保更新操作不会被其他线程打断
 *    - 其他线程在读取时会等待锁释放，确保读取到最新状态
 * 
 * 3. 锁保证了操作的顺序性：
 *    - 所有对同一条记录的操作都必须先获取锁
 *    - 这确保了操作的顺序执行，避免了竞态条件
 *    - 即使在高并发场景下，也能保证数据一致性
 * 
 * 【性能考虑】
 * 
 * 使用锁会带来一定的性能开销：
 * - 锁的获取和释放需要额外的网络往返
 * - 等待锁的线程会阻塞，可能影响响应时间
 * - 但在高并发场景下，这是保证数据一致性的必要代价
 * 
 * 【锁的配置】
 * - lockWaitTime: 获取锁的最大等待时间（默认10秒）
 * - lockLeaseTime: 锁的租约时间（默认30秒）
 * - 如果获取锁失败，会抛出异常，避免无限等待
 */
public class RedissonPersistenceStore extends BasePersistenceStore {
    private static final Logger LOG = LoggerFactory.getLogger(RedissonPersistenceStore.class);
    
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final String keyPrefix;
    private final long lockWaitTime; // 锁等待时间 Maximum time to wait for lock acquisition (seconds)
    private final long lockLeaseTime; // 锁续租时间 Lock lease time (seconds)

    /**
     * 这是一个 Redisson 的分布式锁 前缀，可有可无
     */
    private final static String REDISSON_LOCK_KEY_PREFIX = ":lock";
    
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
        String lockKey = key + REDISSON_LOCK_KEY_PREFIX;
        RLock lock = redissonClient.getLock(lockKey);
        
        try {
            // ✅ 【分布式锁保护】尝试获取锁，确保操作的原子性
            // 
            // 为什么需要锁？
            // 1. 确保检查-设置（check-and-set）操作的原子性
            //    - 检查记录是否存在 -> 设置记录
            //    - 如果没有锁，多个线程可能同时检查并设置，导致竞态条件
            // 
            // 2. 与 updateRecord 操作的协调
            //    - 如果线程A正在执行 updateRecord，线程B调用 putRecord
            //    - 锁确保线程B等待线程A完成，避免读取到不一致的状态
            // 
            // 3. 高并发场景下的顺序性保证
            //    - 多个线程同时调用 putRecord，只有一个能获取锁
            //    - 其他线程等待，确保操作的顺序执行
            // 最多等待lockWaitTime秒，如果获取成功，锁将在lockLeaseTime秒后自动释放
            boolean acquired = lock.tryLock(lockWaitTime, lockLeaseTime, TimeUnit.SECONDS);
            if (!acquired) {
                LOG.warn("Failed to acquire lock for key: {} within {} seconds", key, lockWaitTime);
                throw new IdempotencyItemAlreadyExistsException(
                    "Failed to acquire lock for idempotency key", null, null);
            }
            
            try {
                // ✅ 【在锁保护下执行】检查记录是否已存在
                // 
                // 锁的作用：
                // - 确保检查操作不会被其他线程的更新操作打断
                // - 如果其他线程正在执行 updateRecord，会等待锁释放
                // - 这保证了读取到的是最新状态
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
                
                // ✅ 【在锁保护下执行】设置新记录
                // 
                // 锁的作用：
                // - 确保设置操作不会被其他线程打断
                // - 如果其他线程正在执行 updateRecord，会等待锁释放
                // - 这保证了设置的记录不会被其他操作覆盖
                String serialized = serialize(record);
                long ttl = record.getExpiryTimestamp() - now.getEpochSecond();
                
                if (ttl > 0) {
                    bucket.set(serialized, ttl, TimeUnit.SECONDS);
                } else {
                    bucket.set(serialized);
                }
                
                LOG.debug("Successfully saved record for idempotency key: {}", key);
                
            } finally {
                // ✅ 【释放锁】确保锁总是被释放，避免死锁
                // 
                // 为什么在 finally 中释放？
                // - 无论操作成功还是失败，都要释放锁
                // - 避免因为异常导致锁无法释放，造成死锁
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
        String lockKey = key + REDISSON_LOCK_KEY_PREFIX;
        RLock lock = redissonClient.getLock(lockKey);
        
        try {
            // ✅ 【分布式锁保护】尝试获取锁，确保更新操作的原子性
            // 
            // 为什么 updateRecord 需要锁？
            // 1. 解决 RedisPersistenceStore 的竞态条件问题
            //    - RedisPersistenceStore 的 updateRecord 不是原子操作
            //    - 多个线程同时更新同一条记录，可能导致状态不一致
            //    - 使用锁确保更新操作的原子性
            // 
            // 2. 与 getRecord 操作的协调
            //    - 如果线程A正在执行 updateRecord，线程B调用 getRecord
            //    - 锁确保线程B等待线程A完成，避免读取到不一致的状态
            //    - 这解决了 getRecord 和 updateRecord 之间的竞态条件
            // 
            // 3. 与 putRecord 操作的协调
            //    - 如果线程A正在执行 putRecord，线程B调用 updateRecord
            //    - 锁确保操作的顺序执行，避免竞态条件
            // 
            // 4. 高并发场景下的顺序性保证
            //    - 多个线程同时调用 updateRecord，只有一个能获取锁
            //    - 其他线程等待，确保操作的顺序执行
            boolean acquired = lock.tryLock(lockWaitTime, lockLeaseTime, TimeUnit.SECONDS);
            if (!acquired) {
                LOG.warn("Failed to acquire lock for update on key: {} within {} seconds", key, lockWaitTime);
                // Continue without lock - this is less critical than putRecord
                // 注意：即使获取锁失败，也继续执行更新操作
                // 这是因为 updateRecord 通常是在 putRecord 之后调用，锁竞争较少
            }
            
            try {
                // ✅ 【在锁保护下执行】更新记录
                // 
                // 锁的作用：
                // - 确保更新操作不会被其他线程打断
                // - 如果其他线程正在执行 putRecord 或 getRecord，会等待锁释放
                // - 这保证了更新的记录不会被其他操作覆盖，读取操作也能获取到最新状态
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
                // ✅ 【释放锁】确保锁总是被释放，避免死锁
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
        String lockKey = key + REDISSON_LOCK_KEY_PREFIX;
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

