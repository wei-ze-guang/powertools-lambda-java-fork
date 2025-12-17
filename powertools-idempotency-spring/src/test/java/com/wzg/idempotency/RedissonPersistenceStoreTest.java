package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.DataRecord;
import com.wzg.idempotency.persistence.RedissonPersistenceStore;
import java.util.stream.Collectors;
import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import org.junit.jupiter.api.*;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Redisson 存储测试
 * 
 * 本测试类用于验证 RedissonPersistenceStore 的基本功能，包括：
 * 1. 基本存储和检索功能
 * 2. 异常处理（记录不存在、重复键等）
 * 3. 记录的更新和删除操作
 * 4. TTL（过期时间）功能
 * 5. 并发场景下的幂等性保证
 * 
 * 使用本地 Redis 服务器进行测试（192.168.215.3:6379）
 */
@DisplayName("Redisson 存储测试")
class RedissonPersistenceStoreTest {

    private static final Logger logger = LoggerFactory.getLogger(RedissonPersistenceStoreTest.class);

    private static final String REDIS_HOST = "192.168.215.2";
    private static final int REDIS_PORT = 6379;
    private static final String TEST_KEY_PREFIX = "test:redisson:";

    private static RedissonClient redissonClient;
    private RedissonPersistenceStore redissonStore;
    private IdempotencyConfig config;
    private ExecutionContext executionContext;

    @BeforeAll
    static void setUpRedis() {
        logger.info("========== 连接本地 Redis 服务器（Redisson测试） ==========");
        logger.info("Redis 地址: {}:{}", REDIS_HOST, REDIS_PORT);
        
        try {
            // 配置 Redisson 客户端
            Config redissonConfig = new Config();
            redissonConfig.useSingleServer()
                    .setAddress("redis://" + REDIS_HOST + ":" + REDIS_PORT)
                    .setConnectionPoolSize(10)
                    .setConnectionMinimumIdleSize(5)
                    .setConnectTimeout(5000)
                    .setTimeout(3000);
            
            redissonClient = Redisson.create(redissonConfig);
            
            // 测试连接
            redissonClient.getBucket("test:connection").set("test");
            redissonClient.getBucket("test:connection").delete();
            
            logger.info("✓ Redis 服务器连接成功，Redisson 客户端已连接");
        } catch (Exception e) {
            logger.error("无法连接到 Redis 服务器: {}", e.getMessage());
            logger.error("请确保 Redis 服务器正在运行在 {}:{}", REDIS_HOST, REDIS_PORT);
            redissonClient = null;
        }
    }

    @AfterAll
    static void tearDownRedis() {
        logger.info("========== 关闭 Redis 连接（Redisson测试） ==========");
        if (redissonClient != null) {
            redissonClient.shutdown();
            logger.info("✓ Redisson 客户端已关闭");
        }
    }

    @BeforeEach
    void setUp() {
        // 如果 Redis 未连接，跳过测试
        Assumptions.assumeTrue(redissonClient != null, 
                "Redis 服务器未连接，跳过测试。请确保 Redis 运行在 " + REDIS_HOST + ":" + REDIS_PORT);
        
        logger.info("========== Redisson 存储测试环境初始化 ==========");
        
        redissonStore = new RedissonPersistenceStore(redissonClient, TEST_KEY_PREFIX, 10, 30);
        
        executionContext = new SpringExecutionContext();
        
        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(false) // Redis 测试不使用本地缓存
                .build();
        
        config.setExecutionContext(executionContext);
        redissonStore.configure(config, "testFunction");
        
        // 清理测试数据
        cleanupTestData();
    }

    @AfterEach
    void tearDown() {
        if (redissonClient != null) {
            cleanupTestData();
        }
    }

    private void cleanupTestData() {
        try {
            // 清理所有测试键
            Iterable<String> keys = redissonClient.getKeys().getKeysByPattern(TEST_KEY_PREFIX + "*");
            for (String key : keys) {
                redissonClient.getBucket(key).delete();
            }
            // 清理锁键
            Iterable<String> lockKeys = redissonClient.getKeys().getKeysByPattern(TEST_KEY_PREFIX + "*:lock");
            for (String lockKey : lockKeys) {
                redissonClient.getBucket(lockKey).delete();
            }
        } catch (Exception e) {
            logger.warn("清理测试数据时出错: {}", e.getMessage());
        }
    }

    /**
     * 测试1: 基本存储和检索
     * 
     * 测试目的：验证 RedissonPersistenceStore 的基本功能，包括存储和检索幂等性记录。
     * 
     * 测试步骤：
     * 1. 创建一个 DataRecord 对象，状态为 COMPLETED
     * 2. 使用 putRecord() 方法将记录存储到 Redis
     * 3. 使用 getRecord() 方法从 Redis 检索记录
     * 4. 验证检索到的记录与存储的记录一致
     * 
     * 验证点：
     * - 记录可以成功存储
     * - 记录可以成功检索
     * - 检索到的记录数据完整且正确
     */
    @Test
    @DisplayName("测试1: 基本存储和检索")
    void testRedissonStore_BasicStoreAndRetrieve() {
        logger.info("========== 测试1: 基本存储和检索 ==========");
        
        String idempotencyKey = "test-key-1";
        // 创建一个完整的幂等性记录，包含键、状态、过期时间、响应数据和负载哈希
        DataRecord record = new DataRecord(
                idempotencyKey,
                DataRecord.Status.COMPLETED,  // 状态：已完成
                Instant.now().plusSeconds(3600).getEpochSecond(),  // 1小时后过期
                "{\"result\":\"success\"}",  // 响应数据（JSON格式）
                "payload-hash"  // 负载哈希值，用于验证请求负载是否一致
        );
        
        // 存储记录到 Redis（使用分布式锁保证原子性）
        redissonStore.putRecord(record, Instant.now());
        
        // 从 Redis 检索记录
        DataRecord retrieved = redissonStore.getRecord(idempotencyKey);
        
        // 验证检索到的记录不为空
        assertThat(retrieved).isNotNull();
        // 验证幂等性键一致
        assertThat(retrieved.getIdempotencyKey()).isEqualTo(idempotencyKey);
        // 验证状态一致
        assertThat(retrieved.getStatus()).isEqualTo(DataRecord.Status.COMPLETED);
        // 验证响应数据一致
        assertThat(retrieved.getResponseData()).isEqualTo("{\"result\":\"success\"}");
        
        logger.info("✓ 测试1通过：基本存储和检索功能正常");
    }

    /**
     * 测试2: 记录不存在时抛出异常
     * 
     * 测试目的：验证当尝试检索不存在的幂等性记录时，会抛出正确的异常。
     * 
     * 测试步骤：
     * 1. 尝试检索一个不存在的幂等性键
     * 2. 验证抛出了 IdempotencyItemNotFoundException 异常
     * 
     * 验证点：
     * - 不存在的键会抛出异常
     * - 异常类型正确（IdempotencyItemNotFoundException）
     * 
     * 业务意义：确保系统能够正确处理记录不存在的情况，避免返回空值导致业务逻辑错误。
     */
    @Test
    @DisplayName("测试2: 记录不存在时抛出异常")
    void testRedissonStore_RecordNotFound() {
        logger.info("========== 测试2: 记录不存在时抛出异常 ==========");
        
        // 尝试检索一个不存在的键，应该抛出 IdempotencyItemNotFoundException 异常
        assertThatThrownBy(() -> redissonStore.getRecord("non-existent-key"))
                .isInstanceOf(IdempotencyItemNotFoundException.class);
        
        logger.info("✓ 测试2通过：记录不存在时正确抛出异常");
    }

    /**
     * 测试3: 重复存储相同键应抛出异常
     * 
     * 测试目的：验证幂等性的核心功能 - 相同的幂等性键只能存储一次，重复存储会抛出异常。
     * 
     * 测试步骤：
     * 1. 使用相同的幂等性键创建两个 DataRecord 对象
     * 2. 第一次存储应该成功
     * 3. 第二次存储相同键时应该抛出 IdempotencyItemAlreadyExistsException 异常
     * 
     * 验证点：
     * - 第一次存储成功
     * - 第二次存储抛出异常
     * - 异常类型正确（IdempotencyItemAlreadyExistsException）
     * 
     * 业务意义：这是幂等性的核心保证 - 确保相同的请求（相同的幂等性键）只会被执行一次。
     * 分布式锁机制确保了在高并发场景下，只有一个请求能够成功存储记录。
     */
    @Test
    @DisplayName("测试3: 重复存储相同键应抛出异常")
    void testRedissonStore_DuplicateKey() {
        logger.info("========== 测试3: 重复存储相同键应抛出异常 ==========");
        
        String idempotencyKey = "test-key-2";
        Instant now = Instant.now();
        
        // 创建第一个记录，状态为 INPROGRESS（执行中）
        DataRecord record1 = new DataRecord(
                idempotencyKey,
                DataRecord.Status.INPROGRESS,  // 状态：执行中
                now.plusSeconds(3600).getEpochSecond(),  // 1小时后过期
                null,  // 执行中时还没有响应数据
                "payload-hash"  // 负载哈希
        );
        
        // 创建第二个记录，使用相同的幂等性键
        DataRecord record2 = new DataRecord(
                idempotencyKey,  // 相同的键
                DataRecord.Status.INPROGRESS,
                now.plusSeconds(3600).getEpochSecond(),
                null,
                "payload-hash"
        );
        
        // 第一次存储应该成功（使用分布式锁保证原子性）
        redissonStore.putRecord(record1, now);
        logger.info("第一次存储成功");
        
        // 第二次存储相同键时应该抛出异常（因为记录已存在且未过期）
        assertThatThrownBy(() -> redissonStore.putRecord(record2, now))
                .isInstanceOf(IdempotencyItemAlreadyExistsException.class);
        
        logger.info("✓ 测试3通过：重复存储相同键时正确抛出异常，幂等性保证生效");
    }

    /**
     * 测试4: 更新记录
     * 
     * 测试目的：验证可以更新已存在的幂等性记录，例如将状态从 INPROGRESS 更新为 COMPLETED。
     * 
     * 测试步骤：
     * 1. 存储一个状态为 INPROGRESS 的记录（表示请求正在处理中）
     * 2. 使用 updateRecord() 方法将记录更新为 COMPLETED 状态，并添加响应数据
     * 3. 检索记录并验证更新后的状态和数据
     * 
     * 验证点：
     * - 记录可以成功更新
     * - 更新后的状态正确（COMPLETED）
     * - 更新后的响应数据正确
     * 
     * 业务意义：在实际业务中，请求处理完成后需要更新记录状态和响应数据，
     * 这样后续的重复请求可以直接返回已缓存的结果，而不需要重新执行。
     */
    @Test
    @DisplayName("测试4: 更新记录")
    void testRedissonStore_UpdateRecord() {
        logger.info("========== 测试4: 更新记录 ==========");
        
        String idempotencyKey = "test-key-3";
        Instant now = Instant.now();
        
        // 创建初始记录，状态为 INPROGRESS（请求正在处理中）
        DataRecord record1 = new DataRecord(
                idempotencyKey,
                DataRecord.Status.INPROGRESS,  // 状态：执行中
                now.plusSeconds(3600).getEpochSecond(),
                null,  // 执行中时还没有响应数据
                "payload-hash"
        );
        
        // 创建更新后的记录，状态为 COMPLETED（请求已完成）
        DataRecord record2 = new DataRecord(
                idempotencyKey,  // 相同的键
                DataRecord.Status.COMPLETED,  // 状态：已完成
                now.plusSeconds(3600).getEpochSecond(),
                "{\"result\":\"completed\"}",  // 响应数据
                "payload-hash"
        );
        
        // 存储初始记录（使用分布式锁）
        redissonStore.putRecord(record1, now);
        logger.info("初始记录已存储，状态：INPROGRESS");
        
        // 更新记录（使用分布式锁保证原子性）
        redissonStore.updateRecord(record2);
        logger.info("记录已更新，状态：COMPLETED");
        
        // 验证更新后的记录
        DataRecord retrieved = redissonStore.getRecord(idempotencyKey);
        // 验证状态已更新为 COMPLETED
        assertThat(retrieved.getStatus()).isEqualTo(DataRecord.Status.COMPLETED);
        // 验证响应数据已更新
        assertThat(retrieved.getResponseData()).isEqualTo("{\"result\":\"completed\"}");
        
        logger.info("✓ 测试4通过：记录更新功能正常");
    }

    /**
     * 测试5: 删除记录
     * 
     * 测试目的：验证可以删除已存在的幂等性记录。
     * 
     * 测试步骤：
     * 1. 存储一个幂等性记录
     * 2. 验证记录存在
     * 3. 删除记录
     * 4. 验证记录已删除（检索时抛出异常）
     * 
     * 验证点：
     * - 记录可以成功删除
     * - 删除后检索会抛出 IdempotencyItemNotFoundException 异常
     * 
     * 业务意义：在某些场景下，可能需要手动删除幂等性记录（例如处理失败后清理），
     * 删除后相同的请求可以重新执行。
     */
    @Test
    @DisplayName("测试5: 删除记录")
    void testRedissonStore_DeleteRecord() {
        logger.info("========== 测试5: 删除记录 ==========");
        
        String idempotencyKey = "test-key-4";
        DataRecord record = new DataRecord(
                idempotencyKey,
                DataRecord.Status.COMPLETED,
                Instant.now().plusSeconds(3600).getEpochSecond(),
                "{\"result\":\"success\"}",
                "payload-hash"
        );
        
        // 存储记录
        redissonStore.putRecord(record, Instant.now());
        logger.info("记录已存储");
        
        // 验证记录存在
        assertThat(redissonStore.getRecord(idempotencyKey)).isNotNull();
        logger.info("记录存在验证通过");
        
        // 删除记录（使用分布式锁保证原子性）
        redissonStore.deleteRecord(idempotencyKey);
        logger.info("记录已删除");
        
        // 验证记录已删除（检索时应该抛出异常）
        assertThatThrownBy(() -> redissonStore.getRecord(idempotencyKey))
                .isInstanceOf(IdempotencyItemNotFoundException.class);
        
        logger.info("✓ 测试5通过：记录删除功能正常");
    }

    /**
     * 测试6: TTL 过期测试
     * 
     * 测试目的：验证幂等性记录的过期机制，过期后的记录可以被重新存储和执行。
     * 
     * 测试步骤：
     * 1. 创建一个短期配置（2秒过期）
     * 2. 存储一个记录，过期时间为2秒
     * 3. 立即检索，验证记录存在
     * 4. 等待3秒（超过过期时间）
     * 5. 尝试重新存储相同键的记录，应该成功（因为原记录已过期）
     * 
     * 验证点：
     * - 记录在过期前可以正常检索
     * - 记录过期后可以重新存储
     * - TTL 配置生效
     * 
     * 业务意义：TTL（Time To Live）机制确保幂等性记录不会永久保存，
     * 过期后的请求可以重新执行，这对于需要定期更新的业务场景很重要。
     */
    @Test
    @DisplayName("测试6: TTL 过期测试")
    void testRedissonStore_TTLExpiration() throws InterruptedException {
        logger.info("========== 测试6: TTL 过期测试 ==========");
        
        String idempotencyKey = "test-key-5";
        Instant now = Instant.now();
        
        // 创建短期配置（2秒过期）- 用于测试过期机制
        IdempotencyConfig shortConfig = IdempotencyConfig.builder()
                .withExpiration(Duration.ofSeconds(2))  // 设置2秒过期
                .withUseLocalCache(false)  // 不使用本地缓存，确保从 Redis 读取
                .build();
        
        shortConfig.setExecutionContext(executionContext);
        
        // 创建新的 store 实例以应用短期配置
        RedissonPersistenceStore shortStore = new RedissonPersistenceStore(redissonClient, TEST_KEY_PREFIX, 10, 30);
        shortStore.configure(shortConfig, "testFunction");
        
        // 创建记录，过期时间为2秒后
        DataRecord record = new DataRecord(
                idempotencyKey,
                DataRecord.Status.COMPLETED,
                now.plusSeconds(2).getEpochSecond(),  // 2秒后过期
                "{\"result\":\"success\"}",
                "payload-hash"
        );
        
        // 存储记录
        shortStore.putRecord(record, now);
        logger.info("记录已存储，将在2秒后过期");
        
        // 立即检索应该成功（记录还未过期）
        assertThat(shortStore.getRecord(idempotencyKey)).isNotNull();
        logger.info("记录存在验证通过（未过期）");
        
        // 等待3秒（超过过期时间）
        logger.info("等待3秒，让记录过期...");
        Thread.sleep(3000);
        
        // 过期后应该可以重新存储（因为原记录已过期）
        DataRecord newRecord = new DataRecord(
                idempotencyKey,  // 相同的键
                DataRecord.Status.COMPLETED,
                Instant.now().plusSeconds(2).getEpochSecond(),
                "{\"result\":\"new-success\"}",  // 新的响应数据
                "payload-hash"
        );
        
        // 应该可以重新存储（因为原记录已过期，putRecord 会检查过期时间）
        shortStore.putRecord(newRecord, Instant.now());
        logger.info("过期后重新存储成功");
        
        logger.info("✓ 测试6通过：TTL 过期机制正常工作，过期后可以重新执行");
    }

    /**
     * 测试7: 并发测试 - 多个线程同时存储相同键
     * 
     * 测试目的：验证在高并发场景下，Redisson 分布式锁能够保证幂等性，
     * 确保多个线程同时尝试存储相同键时，只有一个线程能够成功。
     * 
     * 测试步骤：
     * 1. 创建20个线程，所有线程都尝试存储相同的幂等性键
     * 2. 使用 CountDownLatch 确保所有线程同时开始执行
     * 3. 等待所有线程完成
     * 4. 验证只有一个线程成功存储，其他线程都抛出异常
     * 
     * 验证点：
     * - 只有一个线程成功存储（successCount == 1）
     * - 其他线程都抛出 IdempotencyItemAlreadyExistsException（exceptionCount == 19）
     * - 实际执行次数为1（executionCount == 1）
     * 
     * 业务意义：这是幂等性在高并发场景下的核心保证。分布式锁机制确保即使有大量并发请求，
     * 相同的请求也只会被执行一次，避免了重复执行导致的业务问题（如重复扣款、重复下单等）。
     */
    @Test
    @DisplayName("测试7: 并发测试 - 多个线程同时存储相同键")
    void testRedissonStore_Concurrency() throws InterruptedException {
        logger.info("========== 测试7: 并发测试 ==========");
        logger.info("测试场景：20个线程同时尝试存储相同的幂等性键");
        
        String idempotencyKey = "test-key-concurrent";
        int threadCount = 20;
        // CountDownLatch 用于确保所有线程同时开始执行
        CountDownLatch latch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);  // 成功存储的线程数
        AtomicInteger exceptionCount = new AtomicInteger(0);  // 抛出异常的线程数
        AtomicInteger executionCount = new AtomicInteger(0);  // 实际执行的次数
        
        Instant now = Instant.now();
        
        // 创建20个线程，每个线程都尝试存储相同的键
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            new Thread(() -> {
                try {
                    latch.countDown();  // 减少计数
                    latch.await();  // 等待所有线程准备就绪，然后同时开始
                    
                    // 所有线程尝试存储相同的记录
                    DataRecord record = new DataRecord(
                            idempotencyKey,  // 相同的键
                            DataRecord.Status.INPROGRESS,
                            now.plusSeconds(3600).getEpochSecond(),
                            null,
                            "payload-hash"
                    );
                    
                    // 尝试存储（使用分布式锁，只有一个线程能成功）
                    redissonStore.putRecord(record, now);
                    successCount.incrementAndGet();
                    executionCount.incrementAndGet();
                    logger.debug("线程 {} 存储成功", threadId);
                } catch (IdempotencyItemAlreadyExistsException e) {
                    // 其他线程会捕获此异常（因为记录已存在）
                    exceptionCount.incrementAndGet();
                    logger.debug("线程 {} 抛出 IdempotencyItemAlreadyExistsException", threadId);
                } catch (Exception e) {
                    logger.error("线程 {} 发生异常: {}", threadId, e.getMessage());
                    exceptionCount.incrementAndGet();
                }
            }).start();
        }
        
        // 等待所有线程完成（最多等待5秒）
        Thread.sleep(5000);
        
        logger.info("   成功请求数: {}", successCount.get());
        logger.info("   失败请求数: {}", exceptionCount.get());
        logger.info("   实际执行次数: {}", executionCount.get());
        
        // 验证：应该只有一个线程成功存储（分布式锁保证）
        assertThat(successCount.get()).isEqualTo(1);
        // 验证：其他19个线程都抛出异常
        assertThat(exceptionCount.get()).isEqualTo(threadCount - 1);
        // 验证：实际执行次数为1（幂等性保证）
        assertThat(executionCount.get()).isEqualTo(1);
        
        logger.info("✓ 测试7通过：分布式锁在高并发场景下保证了幂等性，只有一个请求成功执行");
    }
}

