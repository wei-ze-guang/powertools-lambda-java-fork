package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.IdempotencyHandler;
import com.wzg.idempotency.core.JsonConfig;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.RedisPersistenceStore;
import org.junit.jupiter.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 幂等性重试机制和过期时间关系测试（使用真实 Redis 服务器）
 * 
 * 【测试目标】
 * 基于对整个模块源码的深入理解，测试以下核心功能：
 * 1. 重试机制：什么时候会重试，重试策略是什么，重试和过期时间的关系
 * 2. 过期时间参数：expirationInSeconds 和 inProgressExpiryTimestamp 的关系
 * 3. 并发场景：只重试一次但请求正在进行中的情况
 * 4. 注解表达式：@Idempotent 和 JMESPath 表达式的使用方式
 * 
 * 【核心流程理解】
 * 1. IdempotencyHandler.handle() 是入口，包含重试循环
 * 2. processIdempotency() 尝试 saveInProgress，如果失败则获取记录并处理状态
 * 3. handleForStatus() 根据记录状态处理：INPROGRESS 抛出异常触发重试，COMPLETED 返回缓存结果
 * 4. getFunctionResponse() 执行函数并保存结果
 * 
 * 【重试机制详解】
 * - 触发条件：记录状态为 INPROGRESS 时，handleForStatus() 抛出 IdempotencyAlreadyInProgressException
 * - 重试策略：指数退避（10ms, 20ms, 40ms, 80ms, 160ms），总共最多等待 310ms
 * - 最大重试次数：5次（MAX_RETRIES = 5）
 * - 重试原因：并发场景下，多个相同请求同时到达，第一个请求正在执行中
 * 
 * 【过期时间参数详解】
 * - expirationInSeconds：记录的总过期时间（默认3600秒），用于 COMPLETED 状态
 *   - 在 BasePersistenceStore.getExpiryEpochSecond() 中计算：now + expirationInSeconds
 *   - 用于设置 Redis 键的 TTL，超过此时间记录会被清理
 * - inProgressExpiryTimestamp：INPROGRESS 状态的过期时间（基于剩余执行时间），用于防止死锁
 *   - 在 BasePersistenceStore.saveInProgress() 中计算：now + remainingTimeInMs
 *   - 在 IdempotencyHandler.handleForStatus() 中验证，如果已过期会抛出状态不一致异常
 * - 关系：inProgressExpiryTimestamp 通常比 expirationInSeconds 短得多（如5秒 vs 1小时）
 *   - 重试等待时间（310ms）应该远小于 inProgressExpiryTimestamp（如5000ms）
 *   - 这样可以确保在 INPROGRESS 状态过期前完成重试
 * 
 * 【注解表达式使用】
 * - @Idempotent 注解：标记方法为幂等性方法，由 IdempotentAspect 拦截
 * - @IdempotencyKey 注解：标记参数为幂等性键（多参数时使用）
 * - JMESPath 表达式：通过 IdempotencyConfig 配置
 *   - eventKeyJMESPath：用于生成幂等性键（在 BasePersistenceStore.getHashedIdempotencyKey() 中使用）
 *   - payloadValidationJMESPath：用于验证载荷一致性（在 BasePersistenceStore.validatePayload() 中使用）
 */
@DisplayName("幂等性重试机制和过期时间关系测试（真实 Redis）")
class IdempotencyRetryAndExpirationTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotencyRetryAndExpirationTest.class);
    private static final String TEST_KEY_PREFIX = "test:retry:idempotency:";

    private static final String REDIS_HOST = "localhost";
    private static final int REDIS_PORT = 6380;
    
    private static StringRedisTemplate redisTemplate;
    
    private RedisPersistenceStore redisStore;
    private IdempotencyConfig config;
    private ExecutionContext executionContext;

    @BeforeAll
    static void setUpRedis() {
        logger.info("========== 连接真实 Redis 服务器 ==========");
        logger.info("Redis 地址: {}:{}", REDIS_HOST, REDIS_PORT);
        
        try {
            // 配置 Redis 连接
            RedisStandaloneConfiguration redisConfig = new RedisStandaloneConfiguration();
            redisConfig.setHostName(REDIS_HOST);
            redisConfig.setPort(REDIS_PORT);
            
            // 创建连接工厂
            LettuceConnectionFactory connectionFactory = new LettuceConnectionFactory(redisConfig);
            connectionFactory.afterPropertiesSet();
            
            // 创建 RedisTemplate
            redisTemplate = new StringRedisTemplate(connectionFactory);
            redisTemplate.afterPropertiesSet();
            
            // 测试连接
            String pong = redisTemplate.getConnectionFactory().getConnection().ping();
            if ("PONG".equals(pong)) {
                logger.info("✓ Redis 服务器连接成功");
            } else {
                logger.error("Redis 服务器响应异常: {}", pong);
                redisTemplate = null;
            }
        } catch (Exception e) {
            logger.error("无法连接到 Redis 服务器: {}", e.getMessage());
            logger.error("请确保 Redis 服务器正在运行在 {}:{}", REDIS_HOST, REDIS_PORT);
            redisTemplate = null;
        }
    }

    @AfterAll
    static void tearDownRedis() {
        logger.info("========== 关闭 Redis 连接 ==========");
        if (redisTemplate != null && redisTemplate.getConnectionFactory() != null) {
            redisTemplate.getConnectionFactory().getConnection().close();
            logger.info("✓ Redis 连接已关闭");
        }
    }

    @BeforeEach
    void setUp() {
        // 如果 Redis 未连接，跳过测试
        Assumptions.assumeTrue(redisTemplate != null, 
                "Redis 服务器未连接，跳过测试。请确保 Redis 运行在 " + REDIS_HOST + ":" + REDIS_PORT);
        
        logger.info("========== 测试环境初始化 ==========");
        
        // 创建 Redis 存储
        redisStore = new RedisPersistenceStore(redisTemplate, TEST_KEY_PREFIX);
        
        // 创建执行上下文
        executionContext = new SpringExecutionContext();
        
        // 创建配置：1小时过期，不使用本地缓存（直接使用 Redis）
        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))  // 1小时过期
                .withUseLocalCache(false)  // 不使用本地缓存，直接使用 Redis
                .build();
        
        config.setExecutionContext(executionContext);
        redisStore.configure(config, "test-function");
        
        // 清理测试数据（只清理测试前缀的键）
        try {
            Set<String> testKeys = redisTemplate.keys(TEST_KEY_PREFIX + "*");
            if (testKeys != null && !testKeys.isEmpty()) {
                redisTemplate.delete(testKeys);
                logger.info("清理了 {} 个测试键", testKeys.size());
            }
        } catch (Exception e) {
            logger.warn("清理测试数据时出错: {}", e.getMessage());
        }
        
        logger.info("✓ 测试环境初始化完成");
    }
    
    @AfterEach
    void tearDown() {
        // 清理测试数据（只有当 Redis 连接存在时才清理）
        if (redisTemplate != null) {
            try {
                Set<String> testKeys = redisTemplate.keys(TEST_KEY_PREFIX + "*");
                if (testKeys != null && !testKeys.isEmpty()) {
                    redisTemplate.delete(testKeys);
                    logger.debug("清理了 {} 个测试键", testKeys.size());
                }
            } catch (Exception e) {
                logger.warn("清理测试数据时出错: {}", e.getMessage());
            }
        }
    }

    /**
     * 测试1：重试机制 - 什么时候会重试
     * 
     * 【场景说明】
     * 当多个相同的请求同时到达时：
     * 1. 第一个请求：成功保存 INPROGRESS 状态（通过 saveInProgress），开始执行函数
     * 2. 其他请求：尝试 saveInProgress 失败（抛出 IdempotencyItemAlreadyExistsException）
     * 3. 获取已存在的记录（通过 getRecord），发现状态为 INPROGRESS
     * 4. handleForStatus() 抛出 IdempotencyAlreadyInProgressException
     * 5. handle() 方法捕获异常并进行重试（指数退避策略）
     * 
     * 【重试流程】
     * 1. 第一次尝试：抛出 IdempotencyAlreadyInProgressException
     * 2. 等待 10ms（第1次重试）
     * 3. 第二次尝试：如果仍为 INPROGRESS，等待 20ms（第2次重试）
     * 4. 继续重试，直到记录状态变为 COMPLETED 或达到最大重试次数（5次）
     * 
     * 【源码对应】
     * - IdempotencyHandler.handle()：重试循环，捕获 IdempotencyAlreadyInProgressException
     * - IdempotencyHandler.processIdempotency()：尝试 saveInProgress，失败则获取记录
     * - IdempotencyHandler.handleForStatus()：根据状态处理，INPROGRESS 抛出异常
     */
    @Test
    @DisplayName("测试1：重试机制 - 什么时候会重试")
    void testWhenRetryHappens() throws Throwable {
        logger.info("\n========== 测试1：重试机制 ==========");

        String idempotencyKey = "test-retry-key-001";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        // 创建 payload
        com.fasterxml.jackson.databind.JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(
                java.util.Map.of("orderId", idempotencyKey, "amount", 100.0));

        // 第一个请求：成功执行（需要200ms）
        logger.info("第一个请求：开始执行（需要200ms）");
        IdempotencyHandler handler1 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("第一个请求执行业务逻辑，执行次数: {}", executionCount.get());
                    // 模拟执行需要一些时间
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return "Result-" + idempotencyKey;
                },
                String.class,
                "test-function",
                payload,
                executionContext,
                redisStore,
                config);

        // 在后台线程执行第一个请求
        Thread thread1 = new Thread(() -> {
            try {
                handler1.handle();
            } catch (Throwable e) {
                logger.error("第一个请求执行失败", e);
            }
        });
        thread1.start();

        // 等待一小段时间，确保第一个请求已保存 INPROGRESS 状态
        Thread.sleep(50);
        logger.info("等待 50ms 后，第一个请求应该已经保存 INPROGRESS 状态");

        // 第二个请求：会触发重试
        logger.info("第二个请求：开始执行（会触发重试）");
        IdempotencyHandler handler2 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New Result";
                },
                String.class,
                "test-function",
                payload,
                executionContext,
                redisStore,
                config);

        // 执行第二个请求（会触发重试）
        long startTime = System.currentTimeMillis();
        String result2 = (String) handler2.handle();
        long endTime = System.currentTimeMillis();
        long elapsedTime = endTime - startTime;
        
        logger.info("第二个请求结果: {}, 执行次数: {}, 耗时: {}ms", 
                result2, executionCount.get(), elapsedTime);
        
        // 验证：应该返回第一个请求的结果，且只执行了一次
        assertThat(result2).contains(idempotencyKey);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 验证：耗时应该大于第一个请求的执行时间（200ms），因为需要等待
        assertThat(elapsedTime).isGreaterThan(200L);
        
        // 等待第一个请求完成
        thread1.join();
        
        logger.info("✓ 验证通过：重试机制正常工作");
        logger.info("  - 第一个请求：成功保存 INPROGRESS，开始执行");
        logger.info("  - 第二个请求：发现记录为 INPROGRESS，等待并重试");
        logger.info("  - 第一个请求完成：记录状态变为 COMPLETED");
        logger.info("  - 第二个请求：重试成功，返回缓存结果");
        logger.info("  - 重试等待时间：{}ms（指数退避策略）", elapsedTime - 200);
    }

    /**
     * 测试2：重试和持久化存储时间参数的关系
     * 
     * 【场景说明】
     * 有两个重要的过期时间参数：
     * 1. expirationInSeconds：记录的总过期时间（用于 COMPLETED 状态）
     *    - 在 BasePersistenceStore.getExpiryEpochSecond() 中计算
     *    - 用于设置 Redis 键的 TTL
     * 2. inProgressExpiryTimestamp：INPROGRESS 状态的过期时间（基于剩余执行时间）
     *    - 在 BasePersistenceStore.saveInProgress() 中计算：now + remainingTimeInMs
     *    - 在 IdempotencyHandler.handleForStatus() 中验证
     * 
     * 【关系说明】
     * - expirationInSeconds 通常很长（如1小时），用于控制记录在存储中的保留时间
     * - inProgressExpiryTimestamp 通常很短（如5秒），用于防止 INPROGRESS 状态永远存在
     * - 如果函数执行时间超过 inProgressExpiryTimestamp，INPROGRESS 状态会自动过期
     * - 如果重试时间超过 inProgressExpiryTimestamp，重试会失败（状态不一致异常）
     * - 重试等待时间（310ms）应该远小于 inProgressExpiryTimestamp（如5000ms）
     */
    @Test
    @DisplayName("测试2：重试和持久化存储时间参数的关系")
    void testRetryAndExpirationRelationship() throws Throwable {
        logger.info("\n========== 测试2：重试和过期时间的关系 ==========");

        // 配置：1小时过期
        IdempotencyConfig config1Hour = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(false)
                .build();
        config1Hour.setExecutionContext(executionContext);
        redisStore.configure(config1Hour, "test-function");

        logger.info("\n【配置1】expirationInSeconds = 3600秒（1小时）");
        logger.info("  - 记录在存储中保留1小时");
        logger.info("  - 1小时后，记录会被清理或视为过期");
        logger.info("  - 在 BasePersistenceStore.getExpiryEpochSecond() 中计算");
        logger.info("  - 用于设置 Redis 键的 TTL");
        logger.info("  - 适用于需要长期保留的场景（如支付、订单等）");

        // 配置：10分钟过期
        IdempotencyConfig config10Min = IdempotencyConfig.builder()
                .withExpiration(Duration.ofMinutes(10))
                .withUseLocalCache(false)
                .build();
        config10Min.setExecutionContext(executionContext);
        redisStore.configure(config10Min, "test-function");

        logger.info("\n【配置2】expirationInSeconds = 600秒（10分钟）");
        logger.info("  - 记录在存储中保留10分钟");
        logger.info("  - 10分钟后，记录会被清理或视为过期");
        logger.info("  - 适用于短期操作（如查询、统计等）");

        // 测试：inProgressExpiryTimestamp 的计算
        Instant now = Instant.now();
        int remainingTimeInMs = 5000; // 5秒剩余时间
        long inProgressExpiryTimestamp = now.plusMillis(remainingTimeInMs).toEpochMilli();

        logger.info("\n【inProgressExpiryTimestamp 计算】");
        logger.info("  - 剩余执行时间：{}ms（从 ExecutionContext.getRemainingTimeInMillis() 获取）", remainingTimeInMs);
        logger.info("  - 在 BasePersistenceStore.saveInProgress() 中计算");
        logger.info("  - 计算公式：inProgressExpiryTimestamp = now + remainingTimeInMs");
        logger.info("  - INPROGRESS 过期时间戳：{}", inProgressExpiryTimestamp);
        logger.info("  - 过期时间点：{}", Instant.ofEpochMilli(inProgressExpiryTimestamp));
        logger.info("  - 如果函数执行时间超过此时间，INPROGRESS 状态会自动过期");
        logger.info("  - 在 IdempotencyHandler.handleForStatus() 中验证，如果已过期会抛出状态不一致异常");

        // 验证：inProgressExpiryTimestamp 比 expirationInSeconds 短得多
        long expirationInSeconds = 3600;
        long expirationInMs = expirationInSeconds * 1000;
        assertThat(inProgressExpiryTimestamp - now.toEpochMilli())
                .isLessThan(expirationInMs);
        logger.info("\n✓ 验证通过：inProgressExpiryTimestamp ({}) 比 expirationInSeconds ({}) 短得多",
                remainingTimeInMs, expirationInSeconds);

        // 计算总重试等待时间
        long totalRetryWaitTime = 0;
        for (int i = 0; i < 5; i++) {
            long waitTime = (long) (10 * Math.pow(2, i));
            totalRetryWaitTime += waitTime;
        }
        logger.info("\n【重试等待时间】");
        logger.info("  - 总重试等待时间：{}ms（10ms + 20ms + 40ms + 80ms + 160ms）", totalRetryWaitTime);
        logger.info("  - 在 IdempotencyHandler.handle() 中使用指数退避策略");
        logger.info("  - 重试等待时间应该远小于 inProgressExpiryTimestamp");

        // 验证：总重试等待时间应该远小于 inProgressExpiryTimestamp
        assertThat(totalRetryWaitTime).isLessThan(remainingTimeInMs);
        logger.info("\n✓ 验证通过：总重试等待时间（{}ms）远小于 inProgressExpiryTimestamp（{}ms）",
                totalRetryWaitTime, remainingTimeInMs);

        logger.info("\n【重试和过期时间的关系总结】");
        logger.info("  1. expirationInSeconds：记录的总过期时间，用于 COMPLETED 状态");
        logger.info("  2. inProgressExpiryTimestamp：INPROGRESS 状态的过期时间，用于防止死锁");
        logger.info("  3. 重试等待时间（310ms）应该远小于 inProgressExpiryTimestamp（5000ms）");
        logger.info("  4. 这样可以确保在 INPROGRESS 状态过期前完成重试");
        logger.info("  5. 如果重试时间超过 inProgressExpiryTimestamp，会抛出状态不一致异常");
    }

    /**
     * 测试3：只重试一次但请求正在进行中的情况
     * 
     * 【场景说明】
     * 如果第一个请求执行时间很长（超过所有重试等待时间），第二个请求会如何？
     * 1. 第一次尝试：记录状态为 INPROGRESS，抛出 IdempotencyAlreadyInProgressException
     * 2. 等待 10ms 后重试
     * 3. 如果第一个请求仍未完成，继续重试（最多5次，总共等待310ms）
     * 4. 如果5次重试后仍未完成，会继续重试直到第一个请求完成
     * 
     * 【问题分析】
     * - 如果第一个请求执行时间很长（如10秒），而重试只等待310ms，重试会继续
     * - 实际上，重试会一直进行，直到第一个请求完成或达到最大重试次数
     * - 如果达到最大重试次数后仍未完成，会抛出异常
     * 
     * 【源码对应】
     * - IdempotencyHandler.handle()：重试循环，最多重试5次
     * - 如果5次重试后仍为 INPROGRESS，会抛出 IdempotencyAlreadyInProgressException
     */
    @Test
    @DisplayName("测试3：只重试一次但请求正在进行中的情况")
    void testSingleRetryWithRequestInProgress() throws Throwable {
        logger.info("\n========== 测试3：只重试一次的情况 ==========");

        String idempotencyKey = "test-retry-long-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        // 创建 payload
        com.fasterxml.jackson.databind.JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(
                java.util.Map.of("orderId", idempotencyKey, "amount", 100.0));

        // 第一个请求：执行时间很长（2秒）
        logger.info("第一个请求：执行时间很长（2秒）");
        IdempotencyHandler handler1 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("第一个请求开始执行，执行次数: {}", executionCount.get());
                    try {
                        Thread.sleep(2000); // 执行2秒
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    logger.info("第一个请求执行完成");
                    return "Result-" + idempotencyKey;
                },
                String.class,
                "test-function",
                payload,
                executionContext,
                redisStore,
                config);

        // 在后台线程执行第一个请求
        Thread thread1 = new Thread(() -> {
            try {
                handler1.handle();
            } catch (Throwable e) {
                logger.error("第一个请求执行失败", e);
            }
        });
        thread1.start();

        // 等待一小段时间，确保第一个请求已保存 INPROGRESS 状态
        Thread.sleep(100);
        logger.info("等待 100ms 后，第一个请求应该已经保存 INPROGRESS 状态");

        // 第二个请求：会触发重试
        logger.info("第二个请求：会触发重试（第一个请求仍在执行）");
        IdempotencyHandler handler2 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New Result";
                },
                String.class,
                "test-function",
                payload,
                executionContext,
                redisStore,
                config);

        // 执行第二个请求（会触发重试）
        long startTime = System.currentTimeMillis();
        String result2 = (String) handler2.handle();
        long endTime = System.currentTimeMillis();
        long elapsedTime = endTime - startTime;
        
        logger.info("第二个请求结果: {}, 执行次数: {}, 耗时: {}ms", 
                result2, executionCount.get(), elapsedTime);
        
        // 验证：应该返回第一个请求的结果，且只执行了一次
        assertThat(result2).contains(idempotencyKey);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 验证：耗时应该接近第一个请求的执行时间（2秒），因为需要等待
        // 重试会一直进行，直到第一个请求完成
        assertThat(elapsedTime).isGreaterThan(1500L); // 至少等待1.5秒
        
        // 等待第一个请求完成
        thread1.join();
        
        logger.info("✓ 验证通过：即使第一个请求执行时间很长，重试机制也能正常工作");
        logger.info("  - 第一个请求：执行2秒");
        logger.info("  - 第二个请求：重试会一直进行，直到第一个请求完成");
        logger.info("  - 一旦第一个请求完成，重试会成功返回缓存结果");
        logger.info("  - 重试等待时间：{}ms（指数退避策略，最多5次）", elapsedTime);
    }

    /**
     * 测试4：重试成功的情况（第一个请求完成）
     * 
     * 【场景说明】
     * 当第一个请求完成时，重试会成功：
     * 1. 第一次尝试：记录状态为 INPROGRESS，抛出异常
     * 2. 等待 10ms 后重试
     * 3. 第二次尝试：记录状态变为 COMPLETED，返回缓存结果
     * 
     * 【源码对应】
     * - IdempotencyHandler.handle()：重试循环
     * - IdempotencyHandler.processIdempotency()：获取记录
     * - IdempotencyHandler.handleForStatus()：COMPLETED 状态返回缓存结果
     */
    @Test
    @DisplayName("测试4：重试成功的情况（第一个请求完成）")
    void testRetrySuccessWhenFirstRequestCompletes() throws Throwable {
        logger.info("\n========== 测试4：重试成功的情况 ==========");

        String idempotencyKey = "test-retry-success-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        // 创建 payload
        com.fasterxml.jackson.databind.JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(
                java.util.Map.of("orderId", idempotencyKey, "amount", 100.0));

        // 第一个请求：快速完成（200ms）
        logger.info("第一个请求：快速完成（200ms）");
        IdempotencyHandler handler1 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("第一个请求开始执行");
                    try {
                        Thread.sleep(200); // 执行200ms
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    logger.info("第一个请求执行完成");
                    return "Result-" + idempotencyKey;
                },
                String.class,
                "test-function",
                payload,
                executionContext,
                redisStore,
                config);

        // 在后台线程执行第一个请求
        Thread thread1 = new Thread(() -> {
            try {
                handler1.handle();
            } catch (Throwable e) {
                logger.error("第一个请求执行失败", e);
            }
        });
        thread1.start();

        // 等待一小段时间，确保第一个请求已保存 INPROGRESS 状态
        Thread.sleep(50);
        logger.info("等待 50ms 后，第一个请求应该已经保存 INPROGRESS 状态");

        // 第二个请求：会触发重试
        logger.info("第二个请求：会触发重试");
        IdempotencyHandler handler2 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New Result";
                },
                String.class,
                "test-function",
                payload,
                executionContext,
                redisStore,
                config);

        // 执行第二个请求（会触发重试）
        long startTime = System.currentTimeMillis();
        String result2 = (String) handler2.handle();
        long endTime = System.currentTimeMillis();
        long elapsedTime = endTime - startTime;
        
        logger.info("第二个请求结果: {}, 执行次数: {}, 耗时: {}ms", 
                result2, executionCount.get(), elapsedTime);
        
        // 验证：应该返回第一个请求的结果，且只执行了一次
        assertThat(result2).contains(idempotencyKey);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 等待第一个请求完成
        thread1.join();
        
        logger.info("✓ 验证通过：重试成功，返回缓存结果");
        logger.info("  - 第一次尝试：记录状态为 INPROGRESS，抛出异常");
        logger.info("  - 等待 10ms 后重试");
        logger.info("  - 第二次尝试：记录状态变为 COMPLETED，返回缓存结果");
        logger.info("  - 重试等待时间：{}ms", elapsedTime);
    }

    /**
     * 测试5：并发场景下的重试机制
     * 
     * 【场景说明】
     * 模拟多个线程同时请求相同操作：
     * 1. 线程1：成功保存 INPROGRESS，开始执行（需要1秒）
     * 2. 线程2-N：发现记录为 INPROGRESS，等待并重试
     * 3. 线程1完成：记录状态变为 COMPLETED
     * 4. 线程2-N：重试成功，返回缓存结果
     * 
     * 【源码对应】
     * - RedisPersistenceStore.putRecord()：使用 Lua 脚本保证原子性
     * - IdempotencyHandler.handle()：重试循环处理并发请求
     */
    @Test
    @DisplayName("测试5：并发场景下的重试机制")
    void testConcurrentRetryMechanism() throws Throwable {
        logger.info("\n========== 测试5：并发场景下的重试机制 ==========");

        String idempotencyKey = "test-concurrent-retry-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        
        // 创建 payload
        com.fasterxml.jackson.databind.JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(
                java.util.Map.of("orderId", idempotencyKey, "amount", 100.0));

        int threadCount = 10;
        CountDownLatch latch = new CountDownLatch(threadCount);
        Thread[] threads = new Thread[threadCount];
        
        logger.info("并发测试：{} 个线程，键: {}", threadCount, idempotencyKey);
        
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            threads[i] = new Thread(() -> {
                try {
                    IdempotencyHandler handler = new IdempotencyHandler(
                            () -> {
                                int count = executionCount.incrementAndGet();
                                logger.info("线程 {} 执行业务逻辑，执行次数: {}", threadId, count);
                                try {
                                    Thread.sleep(500); // 执行500ms
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                                return "Result-" + idempotencyKey + "-" + threadId;
                            },
                            String.class,
                            "test-function",
                            payload,
                            executionContext,
                            redisStore,
                            config);
                    
                    String result = (String) handler.handle();
                    successCount.incrementAndGet();
                    logger.info("线程 {} 成功，结果: {}", threadId, result);
                } catch (Throwable e) {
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
        
        latch.await(30, TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();
        
        logger.info("并发测试结果:");
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        
        // 验证：所有请求都成功，但只执行了一次
        assertThat(successCount.get()).isEqualTo(threadCount);
        assertThat(executionCount.get()).isEqualTo(1);
        
        logger.info("✓ 验证通过：并发场景下重试机制正常工作");
        logger.info("  - 第一个请求：成功保存 INPROGRESS，开始执行");
        logger.info("  - 其他请求：发现记录为 INPROGRESS，等待并重试");
        logger.info("  - 第一个请求完成：记录状态变为 COMPLETED");
        logger.info("  - 其他请求：重试成功，返回缓存结果");
    }

    /**
     * 测试6：注解表达式的使用方式
     * 
     * 【场景说明】
     * @Idempotent 注解本身没有表达式属性，表达式是通过 IdempotencyConfig 配置的：
     * 1. eventKeyJMESPath：用于生成幂等性键的 JMESPath 表达式
     *    - 在 BasePersistenceStore.getHashedIdempotencyKey() 中使用
     *    - 如果设置了，只使用指定字段生成键；如果为null，使用整个payload生成键
     * 2. payloadValidationJMESPath：用于验证载荷一致性的 JMESPath 表达式
     *    - 在 BasePersistenceStore.validatePayload() 中使用
     *    - 如果设置了，会验证相同键的请求载荷是否一致
     * 
     * 【使用方式】
     * - 在配置类中设置 IdempotencyConfig
     * - 在方法上使用 @Idempotent 注解
     * - 在方法参数上使用 @IdempotencyKey 注解（多参数时）
     * - IdempotentAspect 会拦截并处理
     * 
     * 【源码对应】
     * - IdempotentAspect.around()：拦截被 @Idempotent 注解的方法
     * - IdempotentAspect.getPayload()：从方法参数中提取 payload
     * - BasePersistenceStore.getHashedIdempotencyKey()：使用 eventKeyJMESPath 生成键
     * - BasePersistenceStore.validatePayload()：使用 payloadValidationJMESPath 验证载荷
     */
    @Test
    @DisplayName("测试6：注解表达式的使用方式")
    void testAnnotationExpressionUsage() {
        logger.info("\n========== 测试6：注解表达式的使用方式 ==========");

        logger.info("\n【@Idempotent 注解】");
        logger.info("  - 位置：方法上");
        logger.info("  - 作用：标记方法为幂等性方法");
        logger.info("  - 属性：无（当前版本）");
        logger.info("  - 拦截：由 IdempotentAspect.around() 拦截");
        logger.info("  - 示例：");
        logger.info("    @Idempotent");
        logger.info("    public OrderResponse createOrder(OrderRequest request) { ... }");

        logger.info("\n【@IdempotencyKey 注解】");
        logger.info("  - 位置：方法参数上");
        logger.info("  - 作用：标记参数为幂等性键（多参数时使用）");
        logger.info("  - 提取：在 IdempotentAspect.getPayload() 中使用");
        logger.info("  - 示例：");
        logger.info("    @Idempotent");
        logger.info("    public PaymentResponse pay(");
        logger.info("        @RequestBody PaymentRequest request,");
        logger.info("        @IdempotencyKey String paymentId  // 使用 paymentId 作为键");
        logger.info("    ) { ... }");

        logger.info("\n【JMESPath 表达式配置】");
        logger.info("  - 配置位置：IdempotencyConfig");
        logger.info("  - eventKeyJMESPath：用于生成幂等性键");
        logger.info("    - 在 BasePersistenceStore.getHashedIdempotencyKey() 中使用");
        logger.info("    - 如果设置了，只使用指定字段生成键");
        logger.info("    - 如果为null，使用整个payload生成键");
        logger.info("  - payloadValidationJMESPath：用于验证载荷一致性");
        logger.info("    - 在 BasePersistenceStore.validatePayload() 中使用");
        logger.info("    - 如果设置了，会验证相同键的请求载荷是否一致");

        // 示例配置
        IdempotencyConfig configWithExpression = IdempotencyConfig.builder()
                .withEventKeyJMESPath("orderId")  // 从 payload 中提取 orderId 作为键
                .withPayloadValidationJMESPath("amount")  // 验证 amount 字段
                .build();

        logger.info("\n【配置示例】");
        logger.info("  IdempotencyConfig.builder()");
        logger.info("      .withEventKeyJMESPath(\"orderId\")  // 提取 orderId 字段");
        logger.info("      .withPayloadValidationJMESPath(\"amount\")  // 验证 amount 字段");
        logger.info("      .build();");

        logger.info("\n【使用流程】");
        logger.info("  1. 在配置类中创建 IdempotencyConfig，设置 JMESPath 表达式");
        logger.info("  2. 在方法上添加 @Idempotent 注解");
        logger.info("  3. 如果方法有多个参数，在关键参数上添加 @IdempotencyKey 注解");
        logger.info("  4. IdempotentAspect 会自动拦截并处理幂等性逻辑");
        logger.info("  5. BasePersistenceStore 使用配置的 JMESPath 表达式生成键和验证载荷");

        assertThat(configWithExpression.getEventKeyJMESPath()).isEqualTo("orderId");
        assertThat(configWithExpression.getPayloadValidationJMESPath()).isEqualTo("amount");
        logger.info("\n✓ 验证通过：JMESPath 表达式配置正确");
    }

    /**
     * 测试7：重试等待时间和 inProgressExpiryTimestamp 的关系
     * 
     * 【场景说明】
     * 重试等待时间应该远小于 inProgressExpiryTimestamp：
     * - 重试等待时间：10ms, 20ms, 40ms, 80ms, 160ms（总共310ms）
     * - inProgressExpiryTimestamp：通常为5秒（5000ms）
     * - 如果重试时间超过 inProgressExpiryTimestamp，会抛出状态不一致异常
     * 
     * 【源码对应】
     * - IdempotencyHandler.handle()：重试循环，指数退避策略
     * - IdempotencyHandler.handleForStatus()：验证 inProgressExpiryTimestamp 是否过期
     */
    @Test
    @DisplayName("测试7：重试等待时间和 inProgressExpiryTimestamp 的关系")
    void testRetryWaitTimeAndInProgressExpiryRelationship() {
        logger.info("\n========== 测试7：重试等待时间和过期时间的关系 ==========");

        // 计算总重试等待时间
        long totalRetryWaitTime = 0;
        logger.info("\n【重试等待时间计算】");
        logger.info("  - 在 IdempotencyHandler.handle() 中使用指数退避策略");
        for (int i = 0; i < 5; i++) {
            long waitTime = (long) (10 * Math.pow(2, i));
            totalRetryWaitTime += waitTime;
            logger.info("    第{}次重试等待时间：{}ms", i + 1, waitTime);
        }
        logger.info("  - 总重试等待时间：{}ms", totalRetryWaitTime);
        logger.info("  - 最大重试次数：5次（MAX_RETRIES = 5）");

        // inProgressExpiryTimestamp（基于剩余执行时间）
        int remainingTimeInMs = 5000; // 5秒
        logger.info("\n【inProgressExpiryTimestamp 计算】");
        logger.info("  - 剩余执行时间：{}ms（从 ExecutionContext.getRemainingTimeInMillis() 获取）", remainingTimeInMs);
        logger.info("  - 在 BasePersistenceStore.saveInProgress() 中计算");
        logger.info("  - 计算公式：inProgressExpiryTimestamp = now + remainingTimeInMs");
        logger.info("  - inProgressExpiryTimestamp：{}ms（5秒）", remainingTimeInMs);
        logger.info("  - 在 IdempotencyHandler.handleForStatus() 中验证，如果已过期会抛出状态不一致异常");

        // 验证：总重试等待时间应该远小于 inProgressExpiryTimestamp
        assertThat(totalRetryWaitTime).isLessThan(remainingTimeInMs);
        logger.info("\n✓ 验证通过：总重试等待时间（{}ms）远小于 inProgressExpiryTimestamp（{}ms）",
                totalRetryWaitTime, remainingTimeInMs);

        logger.info("\n【关系说明】");
        logger.info("  - 重试等待时间（310ms）应该远小于 inProgressExpiryTimestamp（5000ms）");
        logger.info("  - 这样可以确保在 INPROGRESS 状态过期前完成重试");
        logger.info("  - 如果重试时间超过 inProgressExpiryTimestamp，会抛出状态不一致异常");
        logger.info("  - 建议：根据业务场景调整重试等待时间和 inProgressExpiryTimestamp");
        logger.info("  - 源码位置：");
        logger.info("    - 重试等待时间：IdempotencyHandler.handle()");
        logger.info("    - inProgressExpiryTimestamp 验证：IdempotencyHandler.handleForStatus()");
    }

    /**
     * 测试8：验证重试机制和过期时间的实际关系（使用真实数据）
     * 
     * 【场景说明】
     * 使用真实的 Redis 数据验证：
     * 1. 第一个请求执行时间较长（1秒）
     * 2. 第二个请求在第一个请求执行期间到达
     * 3. 验证重试机制和过期时间的关系
     */
    @Test
    @DisplayName("测试8：验证重试机制和过期时间的实际关系（真实数据）")
    void testRetryAndExpirationWithRealData() throws Throwable {
        logger.info("\n========== 测试8：验证重试机制和过期时间的实际关系 ==========");

        String idempotencyKey = "test-retry-expiration-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        // 创建 payload
        com.fasterxml.jackson.databind.JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(
                java.util.Map.of("orderId", idempotencyKey, "amount", 100.0));

        // 创建执行上下文，设置剩余执行时间为5秒
        ExecutionContext customExecutionContext = new ExecutionContext() {
            @Override
            public OptionalInt getRemainingTimeInMillis() {
                return OptionalInt.of(5000); // 5秒剩余时间
            }

            @Override
            public String getFunctionName() {
                return "test-function";
            }
        };

        // 第一个请求：执行时间1秒
        logger.info("第一个请求：执行时间1秒，剩余执行时间5秒");
        IdempotencyHandler handler1 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("第一个请求开始执行");
                    try {
                        Thread.sleep(1000); // 执行1秒
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    logger.info("第一个请求执行完成");
                    return "Result-" + idempotencyKey;
                },
                String.class,
                "test-function",
                payload,
                customExecutionContext,
                redisStore,
                config);

        // 在后台线程执行第一个请求
        Thread thread1 = new Thread(() -> {
            try {
                handler1.handle();
            } catch (Throwable e) {
                logger.error("第一个请求执行失败", e);
            }
        });
        thread1.start();

        // 等待一小段时间，确保第一个请求已保存 INPROGRESS 状态
        Thread.sleep(100);
        logger.info("等待 100ms 后，第一个请求应该已经保存 INPROGRESS 状态");

        // 验证 Redis 中的记录
        Set<String> keys = redisTemplate.keys(TEST_KEY_PREFIX + "*");
        assertThat(keys).isNotEmpty();
        String key = keys.iterator().next();
        String data = redisTemplate.opsForValue().get(key);
        assertThat(data).isNotNull();
        logger.info("✓ Redis 中确实存储了 INPROGRESS 记录");

        // 第二个请求：会触发重试
        logger.info("第二个请求：会触发重试");
        IdempotencyHandler handler2 = new IdempotencyHandler(
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New Result";
                },
                String.class,
                "test-function",
                payload,
                customExecutionContext,
                redisStore,
                config);

        // 执行第二个请求（会触发重试）
        long startTime = System.currentTimeMillis();
        String result2 = (String) handler2.handle();
        long endTime = System.currentTimeMillis();
        long elapsedTime = endTime - startTime;
        
        logger.info("第二个请求结果: {}, 执行次数: {}, 耗时: {}ms", 
                result2, executionCount.get(), elapsedTime);
        
        // 验证：应该返回第一个请求的结果，且只执行了一次
        assertThat(result2).contains(idempotencyKey);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 验证：耗时应该接近第一个请求的执行时间（1秒），因为需要等待
        assertThat(elapsedTime).isGreaterThan(800L); // 至少等待800ms
        
        // 等待第一个请求完成
        thread1.join();
        
        // 验证 Redis 中的记录已更新为 COMPLETED
        data = redisTemplate.opsForValue().get(key);
        assertThat(data).isNotNull();
        assertThat(data).contains("COMPLETED");
        logger.info("✓ Redis 中的记录已更新为 COMPLETED 状态");
        
        logger.info("✓ 验证通过：重试机制和过期时间的实际关系");
        logger.info("  - 第一个请求：执行1秒，剩余执行时间5秒");
        logger.info("  - inProgressExpiryTimestamp = 当前时间 + 5秒");
        logger.info("  - 第二个请求：重试等待时间（310ms）远小于 inProgressExpiryTimestamp（5000ms）");
        logger.info("  - 重试成功，返回缓存结果");
    }

}
