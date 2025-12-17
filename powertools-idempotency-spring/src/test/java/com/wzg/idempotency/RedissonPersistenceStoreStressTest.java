package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.DataRecord;
import com.wzg.idempotency.persistence.RedissonPersistenceStore;
import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import org.junit.jupiter.api.*;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redisson 存储压力测试
 * 
 * 测试 RedissonPersistenceStore 在高并发场景下的表现
 * 使用嵌入式 Redis 服务器进行测试
 */
@DisplayName("Redisson 存储压力测试")
class RedissonPersistenceStoreStressTest {

    private static final Logger logger = LoggerFactory.getLogger(RedissonPersistenceStoreStressTest.class);

    private static final ThreadLocalRandom  random = ThreadLocalRandom.current();



    private static final String REDIS_HOST = "192.168.215.2";
    private static final int REDIS_PORT = 6379;
    private static final String TEST_KEY_PREFIX = "test:redisson:stress:" + UUID.randomUUID().toString();

    private static RedissonClient redissonClient;
    private RedissonPersistenceStore redissonStore;
    private IdempotencyConfig config;
    private ExecutionContext executionContext;

    @BeforeAll
    static void setUpRedis() {
        logger.info("========== 连接本地 Redis 服务器（Redisson压力测试） ==========");
        logger.info("Redis 地址: {}:{}", REDIS_HOST, REDIS_PORT);
        
        try {
            // 配置 Redisson 客户端（增加连接池大小以支持高并发）
            Config redissonConfig = new Config();
            redissonConfig.useSingleServer()
                    .setAddress("redis://" + REDIS_HOST + ":" + REDIS_PORT)
                    .setConnectionPoolSize(50)
                    .setConnectionMinimumIdleSize(20)
                    .setConnectTimeout(5000)
                    .setTimeout(3000);
            
            redissonClient = Redisson.create(redissonConfig);
            
            // 测试连接
            redissonClient.getBucket("test:connection").set("test");
            redissonClient.getBucket("test:connection").delete();
            
            logger.info("✓ Redis 服务器连接成功，Redisson 客户端已连接（高并发配置）");
        } catch (Exception e) {
            logger.error("无法连接到 Redis 服务器: {}", e.getMessage());
            logger.error("请确保 Redis 服务器正在运行在 {}:{}", REDIS_HOST, REDIS_PORT);
            redissonClient = null;
        }
    }

    @AfterAll
    static void tearDownRedis() {
        logger.info("========== 关闭 Redis 连接（Redisson压力测试） ==========");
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
        
        logger.info("========== Redisson 压力测试环境初始化 ==========");
        
        // 使用更长的锁等待时间和租约时间以支持高并发
        redissonStore = new RedissonPersistenceStore(redissonClient, TEST_KEY_PREFIX, 30, 60);
        
        executionContext = new SpringExecutionContext();
        
        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(false)
                .build();
        
        config.setExecutionContext(executionContext);
        
        redissonStore.configure(config, "testFunction");
        
        // 清理测试数据
        cleanupTestData();
    }

    @AfterEach
    void tearDown() {
        if (redissonClient != null) {
            //cleanupTestData();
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

    @Test
    @DisplayName("压力测试1: 100个并发请求，相同键")
    void testRedissonStore_StressTest_SameKey() throws InterruptedException {
        logger.info("========== 压力测试1: 100个并发请求，相同键 ==========");
        
        String idempotencyKey = "stress-test-key-1";
        int threadCount = 100;
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger exceptionCount = new AtomicInteger(0);
        AtomicInteger executionCount = new AtomicInteger(0);
        
        Instant now = Instant.now();
        
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            new Thread(() -> {
                try {
                    startLatch.await(); // 等待所有线程准备就绪
                    
                    DataRecord record = new DataRecord(
                            idempotencyKey,
                            DataRecord.Status.INPROGRESS,
                            now.plusSeconds(3600).getEpochSecond(),
                            null,
                            "payload-hash"
                    );
                    
                    redissonStore.putRecord(record, now);
                    successCount.incrementAndGet();
                    executionCount.incrementAndGet();
                } catch (IdempotencyItemAlreadyExistsException e) {
                    exceptionCount.incrementAndGet();
                } catch (Exception e) {
                    logger.error("线程 {} 发生异常: {}", threadId, e.getMessage());
                    exceptionCount.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            }).start();
        }
        
        // 所有线程准备就绪，同时开始
        Thread.sleep(100); // 给线程一些时间启动
        startLatch.countDown();
        
        // 等待所有线程完成（最多等待30秒）
        boolean finished = finishLatch.await(30, TimeUnit.SECONDS);
        if (!finished) {
            logger.warn("部分线程未在30秒内完成");
        }
        
        logger.info("   成功请求数: {}", successCount.get());
        logger.info("   失败请求数: {}", exceptionCount.get());
        logger.info("   实际执行次数: {}", executionCount.get());
        
        // 应该只有一个线程成功存储
        assertThat(successCount.get()).isEqualTo(1);
        assertThat(exceptionCount.get()).isEqualTo(threadCount - 1);
        assertThat(executionCount.get()).isEqualTo(1);
        
        logger.info("✓ 压力测试1通过");
    }

    @Test
    @DisplayName("压力测试2: 250个并发请求，50个不同键（每个键5次请求）")
    void testRedissonStore_StressTest_DifferentKeys() throws InterruptedException {
        logger.info("========== 压力测试2: 250个并发请求，50个不同键 ==========");
        
        int keyCount = 50;
        int requestsPerKey = 5;
        int totalThreads = keyCount * requestsPerKey; // 250
        
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(totalThreads);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger exceptionCount = new AtomicInteger(0);
        AtomicInteger executionCount = new AtomicInteger(0);
        
        Instant now = Instant.now();
        
        for (int keyIndex = 0; keyIndex < keyCount; keyIndex++) {
            final String idempotencyKey = "stress-test-key-" + keyIndex;
            
            for (int requestIndex = 0; requestIndex < requestsPerKey; requestIndex++) {
                final int threadId = keyIndex * requestsPerKey + requestIndex;
                new Thread(() -> {
                    try {
                        startLatch.await(); // 等待所有线程准备就绪
                        
                        DataRecord record = new DataRecord(
                                idempotencyKey,
                                DataRecord.Status.INPROGRESS,
                                now.plusSeconds(3600).getEpochSecond(),
                                null,
                                "payload-hash"
                        );
                        
                        redissonStore.putRecord(record, now);
                        successCount.incrementAndGet();
                        executionCount.incrementAndGet();
                    } catch (IdempotencyItemAlreadyExistsException e) {
                        exceptionCount.incrementAndGet();
                    } catch (Exception e) {
                        logger.error("线程 {} (键: {}) 发生异常: {}", threadId, idempotencyKey, e.getMessage());
                        exceptionCount.incrementAndGet();
                    } finally {
                        finishLatch.countDown();
                    }
                }).start();
            }
        }
        
        // 所有线程准备就绪，同时开始
        Thread.sleep(200); // 给线程一些时间启动
        startLatch.countDown();
        
        // 等待所有线程完成（最多等待60秒）
        boolean finished = finishLatch.await(60, TimeUnit.SECONDS);
        if (!finished) {
            logger.warn("部分线程未在60秒内完成");
        }
        
        logger.info("   成功请求数: {}", successCount.get());
        logger.info("   失败请求数: {}", exceptionCount.get());
        logger.info("   实际执行次数: {} (应该等于键的数量: {})", executionCount.get(), keyCount);
        
        // 每个键应该只执行一次，所以总执行次数应该等于键的数量
        assertThat(executionCount.get()).isEqualTo(keyCount);
        assertThat(successCount.get()).isEqualTo(keyCount);
        assertThat(exceptionCount.get()).isEqualTo(totalThreads - keyCount);
        
        logger.info("✓ 压力测试2通过");
    }

    @Test
    @DisplayName("压力测试3: 混合操作 - 存储、更新、删除")
    void testRedissonStore_StressTest_MixedOperations() throws InterruptedException {
        logger.info("========== 压力测试3: 混合操作 ==========");
        
        int keyCount = 20;
        int threadsPerKey = 3; // 每个键3个线程：1个存储，1个更新，1个删除
        int totalThreads = keyCount * threadsPerKey;
        
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(totalThreads);
        AtomicInteger putSuccessCount = new AtomicInteger(0);
        AtomicInteger updateSuccessCount = new AtomicInteger(0);
        AtomicInteger deleteSuccessCount = new AtomicInteger(0);
        AtomicInteger exceptionCount = new AtomicInteger(0);
        
        Instant now = Instant.now();
        
        for (int keyIndex = 0; keyIndex < keyCount; keyIndex++) {
            final String idempotencyKey = "stress-test-mixed-" + keyIndex;
            
            // 线程1: 存储
            new Thread(() -> {
                try {
                    startLatch.await();
                    
                    DataRecord record = new DataRecord(
                            idempotencyKey,
                            DataRecord.Status.INPROGRESS,
                            now.plusSeconds(3600).getEpochSecond(),
                            null,
                            "payload-hash"
                    );
                    
                    redissonStore.putRecord(record, now);
                    putSuccessCount.incrementAndGet();
                } catch (IdempotencyItemAlreadyExistsException e) {
                    exceptionCount.incrementAndGet();
                } catch (Exception e) {
                    exceptionCount.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            }).start();
            
            // 线程2: 更新（延迟启动以确保记录已存在）
            new Thread(() -> {
                try {
                    startLatch.await();
                    Thread.sleep(100); // 等待存储完成
                    
                    DataRecord record = new DataRecord(
                            idempotencyKey,
                            DataRecord.Status.COMPLETED,
                            now.plusSeconds(3600).getEpochSecond(),
                            "{\"result\":\"updated\"}",
                            "payload-hash"
                    );
                    
                    redissonStore.updateRecord(record);
                    updateSuccessCount.incrementAndGet();
                } catch (Exception e) {
                    exceptionCount.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            }).start();
            
            // 线程3: 删除（延迟启动以确保记录已存在）
            new Thread(() -> {
                try {
                    startLatch.await();
                    Thread.sleep(200); // 等待更新完成
                    
                    redissonStore.deleteRecord(idempotencyKey);
                    deleteSuccessCount.incrementAndGet();
                } catch (Exception e) {
                    exceptionCount.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            }).start();
        }
        
        // 所有线程准备就绪，同时开始
        Thread.sleep(200);
        startLatch.countDown();
        
        // 等待所有线程完成
        boolean finished = finishLatch.await(30, TimeUnit.SECONDS);
        if (!finished) {
            logger.warn("部分线程未在30秒内完成");
        }
        
        logger.info("   存储成功数: {}", putSuccessCount.get());
        logger.info("   更新成功数: {}", updateSuccessCount.get());
        logger.info("   删除成功数: {}", deleteSuccessCount.get());
        logger.info("   异常数: {}", exceptionCount.get());
        
        // 验证操作基本成功（允许一些失败，因为并发操作）
        assertThat(putSuccessCount.get()).isGreaterThan(0);
        assertThat(updateSuccessCount.get() + deleteSuccessCount.get()).isGreaterThan(0);
        
        logger.info("✓ 压力测试3通过");
    }
}

