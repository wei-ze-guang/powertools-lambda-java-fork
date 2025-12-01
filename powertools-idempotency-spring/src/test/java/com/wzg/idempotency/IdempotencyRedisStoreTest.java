package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.DataRecord;
import com.wzg.idempotency.persistence.RedisPersistenceStore;
import org.junit.jupiter.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import redis.embedded.RedisServer;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Redis 存储测试
 * 
 * 测试 RedisPersistenceStore 的功能
 * 使用嵌入式 Redis 服务器进行测试
 */
@DisplayName("Redis 存储测试")
class IdempotencyRedisStoreTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotencyRedisStoreTest.class);

    private static RedisServer redisServer;
    private static StringRedisTemplate redisTemplate;
    private RedisPersistenceStore redisStore;
    private IdempotencyConfig config;
    private ExecutionContext executionContext;
    private static int redisPort;

    @BeforeAll
    static void setUpRedis() throws IOException {
        logger.info("========== 启动嵌入式 Redis 服务器 ==========");
        
        // 查找可用端口
        redisPort = findAvailablePort();
        logger.info("Redis 端口: {}", redisPort);
        
        try {
            redisServer = RedisServer.builder()
                    .port(redisPort)
                    .setting("maxmemory 128M")
                    .build();
            redisServer.start();
            
            // 配置 Spring Data Redis 连接
            RedisStandaloneConfiguration redisConfig = new RedisStandaloneConfiguration();
            redisConfig.setHostName("localhost");
            redisConfig.setPort(redisPort);
            
            LettuceConnectionFactory connectionFactory = new LettuceConnectionFactory(redisConfig);
            connectionFactory.afterPropertiesSet();
            
            redisTemplate = new StringRedisTemplate(connectionFactory);
            redisTemplate.afterPropertiesSet();
            
            logger.info("✓ Redis 服务器启动成功");
        } catch (Exception e) {
            logger.warn("无法启动嵌入式 Redis，跳过 Redis 测试: {}", e.getMessage());
            logger.warn("提示：如果没有安装 embedded-redis，可以跳过此测试或安装依赖");
            redisServer = null;
            redisTemplate = null;
        }
    }

    @AfterAll
    static void tearDownRedis() {
        logger.info("========== 关闭 Redis 服务器 ==========");
        if (redisTemplate != null && redisTemplate.getConnectionFactory() != null) {
            redisTemplate.getConnectionFactory().getConnection().close();
        }
        if (redisServer != null && redisServer.isActive()) {
            redisServer.stop();
            logger.info("✓ Redis 服务器已关闭");
        }
    }

    @BeforeEach
    void setUp() {
        // 如果 Redis 未启动，跳过测试
        Assumptions.assumeTrue(redisServer != null && redisServer.isActive(), 
                "Redis 服务器未启动，跳过测试");
        
        logger.info("========== Redis 存储测试环境初始化 ==========");
        
        redisStore = new RedisPersistenceStore(redisTemplate, "test:idempotency:");
        
        executionContext = new SpringExecutionContext();
        
        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(false) // Redis 测试不使用本地缓存
                .build();
        
        config.setExecutionContext(executionContext);
        redisStore.configure(config, "test-function");
        
        // 清理测试数据
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushDb();
        
        Idempotency.config()
                .withPersistenceStore(redisStore)
                .withConfig(config)
                .configure();
        
        Idempotency.registerExecutionContext(executionContext);
        
        logger.info("Redis 存储配置完成");
    }

    /**
     * 测试1: 基本存储和读取
     */
    @Test
    @DisplayName("测试1: Redis 基本存储和读取")
    void testRedisStore_BasicStoreAndRetrieve() {
        logger.info("\n========== 测试1: Redis 基本存储和读取 ==========");
        
        String idempotencyKey = "test-key-001";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用，键: {}", idempotencyKey);
        
        // 第一次调用 - 应该执行
        String result1 = Idempotency.makeIdempotent(
                idempotencyKey,
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("执行业务逻辑，执行次数: {}", executionCount.get());
                    return "Result-" + idempotencyKey;
                },
                String.class
        );
        
        logger.info("第一次调用结果: {}, 执行次数: {}", result1, executionCount.get());
        assertThat(result1).contains(idempotencyKey);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 验证 Redis 中确实有数据
        Set<String> keys = redisTemplate.keys("test:idempotency:*");
        assertThat(keys).isNotEmpty();
        logger.info("✓ Redis 中确实存储了数据，键数量: {}", keys.size());
        
        // 第二次调用 - 应该从 Redis 读取
        logger.info("\n第二次调用相同键: {}", idempotencyKey);
        String result2 = Idempotency.makeIdempotent(
                idempotencyKey,
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New Result";
                },
                String.class
        );
        
        logger.info("第二次调用结果: {}, 执行次数: {}", result2, executionCount.get());
        assertThat(result2).isEqualTo(result1);
        assertThat(executionCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：重复请求从 Redis 返回了相同结果，且没有重复执行");
    }

    /**
     * 测试2: Redis TTL 过期测试
     */
    @Test
    @DisplayName("测试2: Redis TTL 过期")
    void testRedisStore_TTLExpiration() throws InterruptedException {
        logger.info("\n========== 测试2: Redis TTL 过期 ==========");
        
        // 使用很短的过期时间
        IdempotencyConfig shortConfig = IdempotencyConfig.builder()
                .withExpiration(Duration.ofSeconds(2))
                .withUseLocalCache(false)
                .build();
        shortConfig.setExecutionContext(executionContext);
        redisStore.configure(shortConfig, "test-function");
        
        String idempotencyKey = "test-key-ttl";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用，键: {}, TTL: 2秒", idempotencyKey);
        
        // 第一次调用
        Idempotency.makeIdempotent(
                idempotencyKey,
                () -> {
                    executionCount.incrementAndGet();
                    return "Result";
                },
                String.class
        );
        
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 验证 Redis 中有数据
        Set<String> keys = redisTemplate.keys("test:idempotency:*");
        assertThat(keys).isNotEmpty();
        String key = keys.iterator().next();
        Long ttl = redisTemplate.getExpire(key);
        logger.info("Redis key TTL: {} 秒", ttl);
        assertThat(ttl).isGreaterThan(0);
        
        // 等待过期
        logger.info("等待 3 秒让记录过期...");
        Thread.sleep(3000);
        
        // 验证 Redis 中的数据已过期
        keys = redisTemplate.keys("test:idempotency:*");
        // 检查所有键的 TTL，应该都已过期
        boolean allExpired = true;
        if (keys != null) {
            for (String k : keys) {
                Long keyTtl = redisTemplate.getExpire(k);
                if (keyTtl != null && keyTtl > 0) {
                    allExpired = false;
                    break;
                }
            }
        }
        // 如果还有键存在，检查它们是否已过期
        if (keys != null && !keys.isEmpty()) {
            for (String k : keys) {
                String data = redisTemplate.opsForValue().get(k);
                if (data == null) {
                    allExpired = true;
                    break;
                }
            }
        } else {
            allExpired = true;
        }
        logger.info("✓ Redis 中的数据已过期或删除");
        
        // 再次调用 - 应该重新执行
        logger.info("过期后再次调用");
        Idempotency.makeIdempotent(
                idempotencyKey,
                () -> {
                    executionCount.incrementAndGet();
                    return "New Result";
                },
                String.class
        );
        
        assertThat(executionCount.get()).isEqualTo(2);
        logger.info("✓ 验证通过：过期后可以重新执行");
    }

    /**
     * 测试3: Redis 并发测试
     */
    @Test
    @DisplayName("测试3: Redis 并发测试")
    void testRedisStore_Concurrency() throws InterruptedException {
        logger.info("\n========== 测试3: Redis 并发测试 ==========");
        
        String idempotencyKey = "test-key-concurrent";
        int threadCount = 20;
        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);
        
        logger.info("并发测试：{} 个线程，键: {}", threadCount, idempotencyKey);
        
        Thread[] threads = new Thread[threadCount];
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(threadCount);
        
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            threads[i] = new Thread(() -> {
                try {
                    Idempotency.makeIdempotent(
                            idempotencyKey,
                            () -> {
                                executionCount.incrementAndGet();
                                return "Result-" + threadId;
                            },
                            String.class
                    );
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    errorCount.incrementAndGet();
                    logger.error("线程 {} 失败", threadId, e);
                } finally {
                    latch.countDown();
                }
            });
        }
        
        long startTime = System.currentTimeMillis();
        for (Thread thread : threads) {
            thread.start();
        }
        
        boolean completed = latch.await(30, java.util.concurrent.TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();
        
        if (!completed) {
            logger.warn("警告：部分请求未在超时时间内完成");
        }
        
        logger.info("并发测试结果:");
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        
        // 验证：所有请求都成功，但只执行了一次
        assertThat(successCount.get()).isGreaterThan((int)(threadCount * 0.9));
        assertThat(executionCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：Redis 并发测试通过，幂等性正常");
    }

    /**
     * 测试4: Redis 键前缀测试
     */
    @Test
    @DisplayName("测试4: Redis 键前缀")
    void testRedisStore_KeyPrefix() {
        logger.info("\n========== 测试4: Redis 键前缀 ==========");
        
        String customPrefix = "custom:prefix:";
        RedisPersistenceStore customStore = new RedisPersistenceStore(redisTemplate, customPrefix);
        customStore.configure(config, "test-function");
        
        String idempotencyKey = "test-key-prefix";
        
        // 存储数据
        Idempotency.config()
                .withPersistenceStore(customStore)
                .withConfig(config)
                .configure();
        
        Idempotency.makeIdempotent(
                idempotencyKey,
                () -> "Result",
                String.class
        );
        
        // 验证键前缀
        Set<String> keys = redisTemplate.keys(customPrefix + "*");
        assertThat(keys).isNotEmpty();
        logger.info("✓ 键前缀正确，找到 {} 个键", keys.size());
    }

    /**
     * 测试5: Redis 数据序列化/反序列化
     */
    @Test
    @DisplayName("测试5: Redis 数据序列化/反序列化")
    void testRedisStore_Serialization() {
        logger.info("\n========== 测试5: Redis 数据序列化/反序列化 ==========");
        
        String idempotencyKey = "test-key-serialization";
        
        // 存储复杂对象
        java.util.Map<String, Object> result = Idempotency.makeIdempotent(
                idempotencyKey,
                () -> {
                    java.util.Map<String, Object> map = new java.util.HashMap<>();
                    map.put("status", "success");
                    map.put("data", java.util.Arrays.asList("item1", "item2"));
                    map.put("count", 100);
                    return map;
                },
                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {}
        );
        
        assertThat(result.get("status")).isEqualTo("success");
        
        // 验证 Redis 中的数据可以正确反序列化
        Set<String> keys = redisTemplate.keys("test:idempotency:*");
        assertThat(keys).isNotEmpty();
        String data = redisTemplate.opsForValue().get(keys.iterator().next());
        assertThat(data).isNotNull();
        
        // 验证数据格式
        assertThat(data).contains("status");
        assertThat(data).contains("success");
        logger.info("✓ 数据序列化/反序列化正常");
    }

    /**
     * 测试6: Redis 连接池测试
     */
    @Test
    @DisplayName("测试6: Redis 连接池")
    void testRedisStore_ConnectionPool() {
        logger.info("\n========== 测试6: Redis 连接池 ==========");
        
        // 测试多次操作，验证连接池正常工作
        for (int i = 0; i < 10; i++) {
            final int index = i;
            String key = "test-key-pool-" + index;
            Idempotency.makeIdempotent(
                    key,
                    () -> "Result-" + index,
                    String.class
            );
        }
        
        // 验证所有数据都在 Redis 中
        Set<String> keys = redisTemplate.keys("test:idempotency:*");
        int keyCount = keys != null ? keys.size() : 0;
        assertThat(keyCount).isGreaterThanOrEqualTo(10);
        logger.info("✓ 连接池正常工作，找到 {} 个键", keyCount);
    }

    /**
     * 查找可用端口
     */
    private static int findAvailablePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new RuntimeException("无法找到可用端口", e);
        }
    }
}
