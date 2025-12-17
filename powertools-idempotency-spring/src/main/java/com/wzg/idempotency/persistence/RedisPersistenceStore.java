package com.wzg.idempotency.persistence;

import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;

/**
 * Redis implementation of PersistenceStore using Spring Data Redis.
 * Requires Spring Data Redis to be configured.
 * 
 * 【并发安全性分析】
 * 
 * ⚠️ 此实现在高并发场景下存在竞态条件问题：
 * 
 * 1. putRecord() 方法：使用 Lua 脚本保证原子性 ✅
 *    - 使用 SET NX 原子操作，确保只有一个线程能成功设置 INPROGRESS 状态
 *    - 在 Lua 脚本中原子性地检查记录是否存在、是否过期
 *    - 避免了检查-设置（check-and-set）的竞态条件
 * 
 * 2. updateRecord() 方法：不是原子操作 ❌
 *    - 使用普通的 SET 操作，没有锁保护
 *    - 在高并发下可能出现以下问题：
 *      a) 多个线程同时更新同一条记录，可能导致状态不一致
 *      b) 在更新过程中，其他线程可能读取到中间状态
 *      c) 如果更新操作很慢，重试的线程可能在更新完成前读取到旧状态
 * 
 * 3. getRecord() 和 updateRecord() 之间的竞态条件 ❌
 *    - 线程A执行 updateRecord (INPROGRESS -> COMPLETED)
 *    - 线程B执行 getRecord，可能在更新过程中读取，看到不一致的状态
 *    - 虽然 Redis 的单个操作是原子的，但 getRecord 和 updateRecord 之间没有事务保护
 * 
 * 4. putRecord() 和 updateRecord() 之间的竞态条件 ❌
 *    - 线程A: putRecord (INPROGRESS) -> 执行函数 -> updateRecord (COMPLETED)
 *    - 线程B: putRecord (发现INPROGRESS) -> 重试 -> getRecord
 *    - 如果线程A的 updateRecord 还未完成，线程B可能看到 INPROGRESS 状态
 *    - 虽然这可以通过重试机制解决，但在极端高并发下仍可能出现问题
 * 
 * 【为什么 RedissonPersistenceStore 更准确？】
 * 
 * RedissonPersistenceStore 使用分布式锁解决了上述问题：
 * 
 * 1. putRecord() 使用锁：
 *    - 获取锁 -> 检查记录 -> 设置记录 -> 释放锁
 *    - 确保整个操作序列是原子的，不会有其他线程干扰
 * 
 * 2. updateRecord() 使用锁：
 *    - 获取锁 -> 更新记录 -> 释放锁
 *    - 确保更新操作不会被其他线程打断
 *    - 其他线程在读取时会等待锁释放，确保读取到最新状态
 * 
 * 3. 锁保证了操作的顺序性：
 *    - 所有对同一条记录的操作都必须先获取锁
 *    - 这确保了操作的顺序执行，避免了竞态条件
 * 
 * 【竞态条件示例】
 * 
 * 场景1：updateRecord 的竞态条件（RedisPersistenceStore）
 * ```
 * 时间线：
 * T1: 线程A调用 updateRecord，开始执行 SET 操作（状态：INPROGRESS -> COMPLETED）
 * T2: 线程B调用 updateRecord，也开始执行 SET 操作（状态：INPROGRESS -> COMPLETED）
 * T3: 线程A的 SET 操作完成
 * T4: 线程B的 SET 操作完成（覆盖了线程A的结果）
 * 结果：虽然最终状态正确，但过程中可能出现不一致
 * ```
 * 
 * 场景2：getRecord 和 updateRecord 的竞态条件（RedisPersistenceStore）
 * ```
 * 时间线：
 * T1: 线程A调用 updateRecord，开始执行 SET 操作
 * T2: 线程B调用 getRecord，读取到旧状态（INPROGRESS）
 * T3: 线程A的 SET 操作完成（状态变为 COMPLETED）
 * T4: 线程B基于旧状态做出决策（可能错误）
 * 结果：线程B读取到了不一致的状态
 * ```
 * 
 * 场景3：使用锁后的正确流程（RedissonPersistenceStore）
 * ```
 * 时间线：
 * T1: 线程A获取锁，调用 updateRecord，执行 SET 操作
 * T2: 线程B尝试获取锁，等待...
 * T3: 线程A的 SET 操作完成，释放锁
 * T4: 线程B获取锁，调用 getRecord，读取到最新状态（COMPLETED）✓
 * 结果：线程B读取到一致的状态
 * ```
 */
public class RedisPersistenceStore extends BasePersistenceStore {
    private static final Logger LOG = LoggerFactory.getLogger(RedisPersistenceStore.class);
    
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String keyPrefix;
    private final DefaultRedisScript<String> putRecordScript;

    public RedisPersistenceStore(StringRedisTemplate redisTemplate) {
        this(redisTemplate, "idempotency:");
    }

    public RedisPersistenceStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.objectMapper = new ObjectMapper();
        this.putRecordScript = loadPutRecordScript();
    }

    private DefaultRedisScript<String> loadPutRecordScript() {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setResultType(String.class);
        try {
            ClassPathResource resource = new ClassPathResource("redis-put-record.lua");
            String scriptContent = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            script.setScriptText(scriptContent);
        } catch (IOException e) {
            LOG.error("Failed to load Redis Lua script", e);
            throw new RuntimeException("Failed to load Redis Lua script", e);
        }
        return script;
    }

    @Override
    public DataRecord getRecord(String idempotencyKey) throws IdempotencyItemNotFoundException {
        String key = keyPrefix + idempotencyKey;
        
        // ⚠️ 【潜在的竞态条件】此方法在 updateRecord 执行时可能读取到不一致的状态
        // 
        // 问题：getRecord 和 updateRecord 之间没有锁保护
        // - 线程A执行 updateRecord (INPROGRESS -> COMPLETED)
        // - 线程B执行 getRecord，可能在更新过程中读取，看到不一致的状态
        // - 虽然 Redis 的单个 GET 操作是原子的，但 getRecord 和 updateRecord 之间没有事务保护
        // 
        // 示例场景：
        // T1: 线程A调用 updateRecord，开始执行 SET 操作（状态：INPROGRESS -> COMPLETED）
        // T2: 线程B调用 getRecord，读取到旧状态（INPROGRESS）
        // T3: 线程A的 SET 操作完成（状态变为 COMPLETED）
        // T4: 线程B基于旧状态做出决策（可能错误）
        // 
        // 【为什么 RedissonPersistenceStore 更准确？】
        // RedissonPersistenceStore 在 updateRecord 中使用锁：
        // - 线程A获取锁 -> 更新记录 -> 释放锁
        // - 线程B调用 getRecord，如果线程A正在更新，会等待锁释放
        // - 这确保了线程B读取到最新状态，避免了竞态条件
        String data = redisTemplate.opsForValue().get(key);
        if (data == null) {
            throw new IdempotencyItemNotFoundException(idempotencyKey);
        }
        return deserialize(data);
    }

    @Override
    public void putRecord(DataRecord record, Instant now) throws IdempotencyItemAlreadyExistsException {
        String key = keyPrefix + record.getIdempotencyKey();
        String serialized = serialize(record);
        long ttl = record.getExpiryTimestamp() - now.getEpochSecond();
        long currentTimestamp = now.getEpochSecond();
        
        // ✅ 【原子性保证】使用 Lua 脚本保证原子操作
        // 
        // Lua 脚本的优势：
        // 1. 原子性：整个脚本在 Redis 服务器端原子执行，不会被其他操作打断
        // 2. 避免了检查-设置（check-and-set）的竞态条件
        // 3. 使用 SET NX 确保只有一个线程能成功设置 INPROGRESS 状态
        // 
        // 脚本执行流程：
        // 1. 尝试 SET NX（如果键不存在则设置）
        // 2. 如果键已存在，获取现有值并检查是否过期
        // 3. 如果未过期，返回 "EXISTS:<json>"
        // 4. 如果已过期，覆盖写入并返回 "OK"
        // 
        // Script returns:
        //   "OK" - key was set successfully (new key or expired key was overwritten)
        //   "EXISTS:<json>" - key exists and is not expired
        // 
        // ⚠️ 但是，putRecord 和 updateRecord 之间仍然存在竞态条件：
        // - 线程A: putRecord (INPROGRESS) -> 执行函数 -> updateRecord (COMPLETED)
        // - 线程B: putRecord (发现INPROGRESS) -> 重试 -> getRecord
        // - 如果线程A的 updateRecord 还未完成，线程B可能看到 INPROGRESS 状态
        // - 虽然可以通过重试解决，但在极端高并发下仍可能出现问题
        // 
        // 【为什么 RedissonPersistenceStore 更准确？】
        // RedissonPersistenceStore 使用分布式锁：
        // - putRecord 和 updateRecord 都使用锁
        // - 确保整个操作序列（putRecord -> 执行函数 -> updateRecord）是原子的
        // - 其他线程在读取时会等待锁释放，确保读取到最新状态
        String result = redisTemplate.execute(
                putRecordScript,
                Collections.singletonList(key),
                serialized,
                String.valueOf(ttl > 0 ? ttl : 0),
                String.valueOf(currentTimestamp)
        );
        
        if (result == null) {
            LOG.warn("Lua script returned null, treating as success");
            return;
        }
        
        if ("OK".equals(result)) {
            // Key was set successfully (either new key or expired key was overwritten)
            return;
        }
        
        // Handle EXISTS case - record exists and is not expired
        if (result.startsWith("EXISTS:")) {
            String existingData = result.substring(7); // Remove "EXISTS:" prefix
            try {
                DataRecord existing = deserialize(existingData);
                throw new IdempotencyItemAlreadyExistsException("Record already exists", null, existing);
            } catch (IdempotencyItemAlreadyExistsException e) {
                throw e;
            } catch (Exception e) {
                LOG.error("Failed to deserialize existing record from Lua script result", e);
                throw new IdempotencyItemAlreadyExistsException("Record already exists but failed to deserialize", null, null);
            }
        }
        
        // Unknown result, log warning but treat as success
        LOG.warn("Unexpected Lua script result: {}, treating as success", result);
    }

    @Override
    public void updateRecord(DataRecord record) {
        String key = keyPrefix + record.getIdempotencyKey();
        String serialized = serialize(record);
        long ttl = record.getExpiryTimestamp() - Instant.now().getEpochSecond();
        
        // ⚠️ 【竞态条件问题】此方法不是原子操作，在高并发下可能出现问题
        // 
        // 问题1：多个线程同时更新同一条记录
        // - 线程A和线程B同时调用 updateRecord
        // - 两个线程都执行 SET 操作，后执行的会覆盖先执行的结果
        // - 虽然最终状态可能正确，但过程中可能出现不一致
        // 
        // 问题2：getRecord 和 updateRecord 之间的竞态条件
        // - 线程A执行 updateRecord (INPROGRESS -> COMPLETED)
        // - 线程B执行 getRecord，可能在更新过程中读取，看到不一致的状态
        // - 虽然 Redis 的单个 SET 操作是原子的，但 getRecord 和 updateRecord 之间没有事务保护
        // 
        // 问题3：重试机制可能读取到中间状态
        // - 线程A: putRecord (INPROGRESS) -> 执行函数 -> updateRecord (COMPLETED)
        // - 线程B: putRecord (发现INPROGRESS) -> 重试 -> getRecord
        // - 如果线程A的 updateRecord 还未完成，线程B可能看到 INPROGRESS 状态
        // - 虽然可以通过重试解决，但在极端高并发下仍可能出现问题
        // 
        // 【为什么 RedissonPersistenceStore 更准确？】
        // RedissonPersistenceStore 使用分布式锁：
        // - 获取锁 -> 更新记录 -> 释放锁
        // - 确保更新操作不会被其他线程打断
        // - 其他线程在读取时会等待锁释放，确保读取到最新状态
        // - 这保证了操作的顺序性，避免了竞态条件
        if (ttl > 0) {
            redisTemplate.opsForValue().set(key, serialized, Duration.ofSeconds(ttl));
        } else {
            redisTemplate.opsForValue().set(key, serialized);
        }
    }

    @Override
    public void deleteRecord(String idempotencyKey) {
        String key = keyPrefix + idempotencyKey;
        redisTemplate.delete(key);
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
