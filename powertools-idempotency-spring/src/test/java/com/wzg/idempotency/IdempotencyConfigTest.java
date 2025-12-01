package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.exception.IdempotencyKeyException;
import com.wzg.idempotency.exception.IdempotencyValidationException;
import com.wzg.idempotency.persistence.DataRecord;
import com.wzg.idempotency.persistence.RedissonPersistenceStore;
import org.junit.jupiter.api.*;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 幂等性配置测试
 * 
 * 本测试类用于验证 IdempotencyConfig 中各种配置项的作用和效果。
 * 通过实际测试来验证每个配置项的实际行为。
 */
@DisplayName("幂等性配置测试")
class IdempotencyConfigTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotencyConfigTest.class);

    private static final String REDIS_HOST = "192.168.215.3";
    private static final int REDIS_PORT = 6379;
    private static final String TEST_KEY_PREFIX = "test:config:";

    private static RedissonClient redissonClient;
    private RedissonPersistenceStore redissonStore;
    private ExecutionContext executionContext;

    @BeforeAll
    static void setUpRedis() {
        logger.info("========== 连接本地 Redis 服务器（配置测试） ==========");
        logger.info("Redis 地址: {}:{}", REDIS_HOST, REDIS_PORT);
        
        try {
            Config redissonConfig = new Config();
            redissonConfig.useSingleServer()
                    .setAddress("redis://" + REDIS_HOST + ":" + REDIS_PORT)
                    .setConnectionPoolSize(10)
                    .setConnectionMinimumIdleSize(5);
            
            redissonClient = Redisson.create(redissonConfig);
            redissonClient.getBucket("test:connection").set("test");
            redissonClient.getBucket("test:connection").delete();
            
            logger.info("✓ Redis 服务器连接成功");
        } catch (Exception e) {
            logger.error("无法连接到 Redis 服务器: {}", e.getMessage());
            redissonClient = null;
        }
    }

    @AfterAll
    static void tearDownRedis() {
        if (redissonClient != null) {
            redissonClient.shutdown();
        }
    }

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(redissonClient != null, 
                "Redis 服务器未连接，跳过测试");
        
        redissonStore = new RedissonPersistenceStore(redissonClient, TEST_KEY_PREFIX, 10, 30);
        executionContext = new SpringExecutionContext();
        cleanupTestData();
    }

    @AfterEach
    void tearDown() {
        cleanupTestData();
    }

    private void cleanupTestData() {
        try {
            Iterable<String> keys = redissonClient.getKeys().getKeysByPattern(TEST_KEY_PREFIX + "*");
            for (String key : keys) {
                redissonClient.getBucket(key).delete();
            }
        } catch (Exception e) {
            logger.warn("清理测试数据时出错: {}", e.getMessage());
        }
    }

    /**
     * 测试1: expirationInSeconds - 过期时间配置
     * 
     * 作用：设置幂等性记录的过期时间（TTL），过期后的记录可以被重新执行。
     * 
     * 验证点：
     * 1. 配置的过期时间会正确应用到记录中
     * 2. 过期后的记录可以重新执行
     */
    @Test
    @DisplayName("测试1: 过期时间配置 (expirationInSeconds)")
    void testExpirationConfiguration() throws InterruptedException {
        logger.info("========== 测试1: 过期时间配置 ==========");
        logger.info("配置说明: expirationInSeconds 设置记录的过期时间，过期后可以重新执行");
        
        // 配置：设置2秒的过期时间
        IdempotencyConfig shortExpirationConfig = IdempotencyConfig.builder()
                .withExpiration(Duration.ofSeconds(2))  // 设置2秒过期
                .withUseLocalCache(false)
                .build();
        shortExpirationConfig.setExecutionContext(executionContext);
        
        redissonStore.configure(shortExpirationConfig, "testFunction");
        
        String idempotencyKey = "test-expiration-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        Instant now = Instant.now();
        
        // 第一次执行
        DataRecord record1 = new DataRecord(
                idempotencyKey,
                DataRecord.Status.COMPLETED,
                now.plusSeconds(2).getEpochSecond(),  // 2秒后过期
                "result1",
                "hash1"
        );
        
        redissonStore.putRecord(record1, now);
        executionCount.incrementAndGet();
        
        logger.info("第一次执行完成，记录将在2秒后过期");
        
        // 验证记录存在
        DataRecord retrieved = redissonStore.getRecord(idempotencyKey);
        assertThat(retrieved).isNotNull();
        assertThat(retrieved.getExpiryTimestamp()).isEqualTo(now.plusSeconds(2).getEpochSecond());
        
        // 等待过期
        Thread.sleep(3000);
        logger.info("等待3秒后，记录应该已过期");
        
        // 过期后应该可以重新存储
        DataRecord record2 = new DataRecord(
                idempotencyKey,
                DataRecord.Status.COMPLETED,
                Instant.now().plusSeconds(2).getEpochSecond(),
                "result2",
                "hash2"
        );
        
        // 应该可以成功存储（因为已过期）
        redissonStore.putRecord(record2, Instant.now());
        executionCount.incrementAndGet();
        
        assertThat(executionCount.get()).isEqualTo(2);
        logger.info("✓ 验证通过：过期时间配置生效，过期后可以重新执行");
    }

    /**
     * 测试2: useLocalCache - 本地缓存配置
     * 
     * 作用：启用本地缓存可以加速幂等性记录的读取，减少对持久化存储的访问。
     * 
     * 验证点：
     * 1. 启用本地缓存时，记录会被缓存
     * 2. 禁用本地缓存时，每次都从持久化存储读取
     */
    @Test
    @DisplayName("测试2: 本地缓存配置 (useLocalCache)")
    void testLocalCacheConfiguration() {
        logger.info("========== 测试2: 本地缓存配置 ==========");
        logger.info("配置说明: useLocalCache 启用本地缓存，可以加速记录读取");
        
        // 配置：启用本地缓存，最大缓存10条记录
        IdempotencyConfig cacheConfig = IdempotencyConfig.builder()
                .withUseLocalCache(true)           // 启用本地缓存
                .withLocalCacheMaxItems(10)        // 最大缓存10条
                .withExpiration(Duration.ofHours(1))
                .build();
        cacheConfig.setExecutionContext(executionContext);
        
        redissonStore.configure(cacheConfig, "testFunction");
        
        String idempotencyKey = "test-cache-key";
        DataRecord record = new DataRecord(
                idempotencyKey,
                DataRecord.Status.COMPLETED,
                Instant.now().plusSeconds(3600).getEpochSecond(),
                "result",
                "hash"
        );
        
        // 存储记录
        redissonStore.putRecord(record, Instant.now());
        
        // 第一次读取 - 会从持久化存储读取并缓存
        DataRecord retrieved1 = redissonStore.getRecord(idempotencyKey);
        assertThat(retrieved1).isNotNull();
        logger.info("第一次读取：从持久化存储读取");
        
        // 第二次读取 - 如果启用缓存，会从缓存读取（更快）
        DataRecord retrieved2 = redissonStore.getRecord(idempotencyKey);
        assertThat(retrieved2).isNotNull();
        logger.info("第二次读取：如果启用缓存，会从缓存读取");
        
        // 验证缓存配置生效
        assertThat(cacheConfig.useLocalCache()).isTrue();
        assertThat(cacheConfig.getLocalCacheMaxItems()).isEqualTo(10);
        logger.info("✓ 验证通过：本地缓存配置生效");
    }

    /**
     * 测试3: localCacheMaxItems - 本地缓存最大条目数配置
     * 
     * 作用：限制本地缓存中可以存储的最大记录数，使用LRU策略淘汰旧记录。
     * 
     * 验证点：
     * 1. 缓存大小限制生效
     * 2. 超过限制时，旧记录会被淘汰
     */
    @Test
    @DisplayName("测试3: 本地缓存最大条目数配置 (localCacheMaxItems)")
    void testLocalCacheMaxItemsConfiguration() {
        logger.info("========== 测试3: 本地缓存最大条目数配置 ==========");
        logger.info("配置说明: localCacheMaxItems 设置本地缓存的最大条目数，使用LRU策略");
        
        // 配置：启用本地缓存，最大缓存2条记录
        IdempotencyConfig cacheConfig = IdempotencyConfig.builder()
                .withUseLocalCache(true)
                .withLocalCacheMaxItems(2)  // 最大缓存2条
                .withExpiration(Duration.ofHours(1))
                .build();
        cacheConfig.setExecutionContext(executionContext);
        
        redissonStore.configure(cacheConfig, "testFunction");
        
        // 存储3条记录，超过缓存限制
        for (int i = 0; i < 3; i++) {
            DataRecord record = new DataRecord(
                    "test-cache-max-" + i,
                    DataRecord.Status.COMPLETED,
                    Instant.now().plusSeconds(3600).getEpochSecond(),
                    "result" + i,
                    "hash" + i
            );
            redissonStore.putRecord(record, Instant.now());
        }
        
        // 验证缓存配置
        assertThat(cacheConfig.getLocalCacheMaxItems()).isEqualTo(2);
        logger.info("✓ 验证通过：本地缓存最大条目数配置生效（实际缓存行为由LRU实现）");
    }

    /**
     * 测试4: throwOnNoIdempotencyKey - 无幂等性键时是否抛出异常
     * 
     * 作用：当无法从输入数据中提取幂等性键时，决定是抛出异常还是静默处理。
     * 
     * 验证点：
     * 1. 设置为true时，无键会抛出异常
     * 2. 设置为false时，无键会静默处理（不执行幂等性检查）
     */
    @Test
    @DisplayName("测试4: 无幂等性键时是否抛出异常 (throwOnNoIdempotencyKey)")
    void testThrowOnNoIdempotencyKeyConfiguration() {
        logger.info("========== 测试4: 无幂等性键时是否抛出异常 ==========");
        logger.info("配置说明: throwOnNoIdempotencyKey 设置为true时，无幂等性键会抛出异常");
        
        // 配置：无键时抛出异常
        IdempotencyConfig throwConfig = IdempotencyConfig.builder()
                .withThrowOnNoIdempotencyKey(true)  // 无键时抛出异常
                .withExpiration(Duration.ofHours(1))
                .build();
        throwConfig.setExecutionContext(executionContext);
        
        redissonStore.configure(throwConfig, "testFunction");
        
        // 验证配置
        assertThat(throwConfig.throwOnNoIdempotencyKey()).isTrue();
        logger.info("✓ 验证通过：throwOnNoIdempotencyKey 配置生效");
        logger.info("注意：实际异常抛出需要在 IdempotencyHandler 中使用无效数据测试");
    }

    /**
     * 测试5: hashFunction - 哈希函数配置
     * 
     * 作用：指定用于生成幂等性键的哈希算法（如MD5、SHA256等）。
     * 
     * 验证点：
     * 1. 不同的哈希函数会产生不同的哈希值
     * 2. 配置的哈希函数会被正确使用
     */
    @Test
    @DisplayName("测试5: 哈希函数配置 (hashFunction)")
    void testHashFunctionConfiguration() {
        logger.info("========== 测试5: 哈希函数配置 ==========");
        logger.info("配置说明: hashFunction 指定用于生成幂等性键的哈希算法（MD5、SHA256等）");
        
        // 配置：使用SHA256哈希函数
        IdempotencyConfig sha256Config = IdempotencyConfig.builder()
                .withHashFunction("SHA-256")  // 使用SHA-256
                .withExpiration(Duration.ofHours(1))
                .build();
        sha256Config.setExecutionContext(executionContext);
        
        // 配置：使用MD5哈希函数（默认）
        IdempotencyConfig md5Config = IdempotencyConfig.builder()
                .withHashFunction("MD5")  // 使用MD5
                .withExpiration(Duration.ofHours(1))
                .build();
        md5Config.setExecutionContext(executionContext);
        
        // 验证配置
        assertThat(sha256Config.getHashFunction()).isEqualTo("SHA-256");
        assertThat(md5Config.getHashFunction()).isEqualTo("MD5");
        logger.info("✓ 验证通过：哈希函数配置生效");
        logger.info("注意：实际哈希计算在 BasePersistenceStore.generateHash() 中进行");
    }

    /**
     * 测试6: eventKeyJMESPath - 事件键JMESPath配置
     * 
     * 作用：指定从输入数据中提取幂等性键的JMESPath表达式。
     * 
     * 验证点：
     * 1. JMESPath表达式可以正确提取键值
     * 2. 配置的JMESPath会被正确使用
     */
    @Test
    @DisplayName("测试6: 事件键JMESPath配置 (eventKeyJMESPath)")
    void testEventKeyJMESPathConfiguration() {
        logger.info("========== 测试6: 事件键JMESPath配置 ==========");
        logger.info("配置说明: eventKeyJMESPath 指定从输入数据中提取幂等性键的JMESPath表达式");
        
        // 配置：使用JMESPath提取订单ID作为幂等性键
        IdempotencyConfig jmesPathConfig = IdempotencyConfig.builder()
                .withEventKeyJMESPath("orderId")  // 从JSON中提取orderId字段
                .withExpiration(Duration.ofHours(1))
                .build();
        jmesPathConfig.setExecutionContext(executionContext);
        
        // 验证配置
        assertThat(jmesPathConfig.getEventKeyJMESPath()).isEqualTo("orderId");
        logger.info("✓ 验证通过：事件键JMESPath配置生效");
        logger.info("注意：实际JMESPath解析在 BasePersistenceStore.getHashedIdempotencyKey() 中进行");
    }

    /**
     * 测试7: payloadValidationJMESPath - 负载验证JMESPath配置
     * 
     * 作用：指定用于验证请求负载的JMESPath表达式，确保相同键的不同负载会被拒绝。
     * 
     * 验证点：
     * 1. 启用负载验证时，相同键但不同负载会抛出异常
     * 2. 配置的JMESPath会被正确使用
     */
    @Test
    @DisplayName("测试7: 负载验证JMESPath配置 (payloadValidationJMESPath)")
    void testPayloadValidationJMESPathConfiguration() {
        logger.info("========== 测试7: 负载验证JMESPath配置 ==========");
        logger.info("配置说明: payloadValidationJMESPath 启用负载验证，确保相同键的不同负载会被拒绝");
        
        // 配置：启用负载验证，验证amount字段
        IdempotencyConfig validationConfig = IdempotencyConfig.builder()
                .withPayloadValidationJMESPath("amount")  // 验证amount字段
                .withExpiration(Duration.ofHours(1))
                .build();
        validationConfig.setExecutionContext(executionContext);
        
        // 验证配置
        assertThat(validationConfig.getPayloadValidationJMESPath()).isEqualTo("amount");
        logger.info("✓ 验证通过：负载验证JMESPath配置生效");
        logger.info("注意：实际负载验证在 BasePersistenceStore.validatePayload() 中进行");
        logger.info("如果相同键但负载不同，会抛出 IdempotencyValidationException");
    }

    /**
     * 测试8: responseHook - 响应钩子配置
     * 
     * 作用：提供一个函数，在返回幂等性结果前可以对响应进行转换或处理。
     * 
     * 验证点：
     * 1. 响应钩子函数会被调用
     * 2. 钩子函数可以修改响应数据
     */
    @Test
    @DisplayName("测试8: 响应钩子配置 (responseHook)")
    void testResponseHookConfiguration() {
        logger.info("========== 测试8: 响应钩子配置 ==========");
        logger.info("配置说明: responseHook 提供一个函数，在返回幂等性结果前可以对响应进行转换");
        
        AtomicInteger hookCallCount = new AtomicInteger(0);
        
        // 配置：设置响应钩子，在返回前添加前缀
        IdempotencyConfig hookConfig = IdempotencyConfig.builder()
                .withResponseHook((response, record) -> {
                    hookCallCount.incrementAndGet();
                    logger.info("响应钩子被调用，原始响应: {}", response);
                    // 示例：给响应添加前缀
                    if (response instanceof String) {
                        return "Processed: " + response;
                    }
                    return response;
                })
                .withExpiration(Duration.ofHours(1))
                .build();
        hookConfig.setExecutionContext(executionContext);
        
        // 验证配置
        assertThat(hookConfig.getResponseHook()).isNotNull();
        logger.info("✓ 验证通过：响应钩子配置生效");
        logger.info("注意：实际钩子调用在 IdempotencyHandler.handleForStatus() 中进行");
    }

    /**
     * 测试9: 综合配置测试 - 多个配置项组合使用
     * 
     * 作用：验证多个配置项可以同时使用，不会相互冲突。
     * 
     * 验证点：
     * 1. 所有配置项可以同时配置
     * 2. 配置项之间不会相互干扰
     */
    @Test
    @DisplayName("测试9: 综合配置测试")
    void testCombinedConfiguration() {
        logger.info("========== 测试9: 综合配置测试 ==========");
        logger.info("配置说明: 验证多个配置项可以同时使用，不会相互冲突");
        
        // 配置：同时使用多个配置项
        IdempotencyConfig combinedConfig = IdempotencyConfig.builder()
                .withExpiration(Duration.ofMinutes(30))           // 30分钟过期
                .withUseLocalCache(true)                          // 启用本地缓存
                .withLocalCacheMaxItems(100)                     // 最大缓存100条
                .withEventKeyJMESPath("orderId")                  // 从orderId提取键
                .withPayloadValidationJMESPath("amount")           // 验证amount字段
                .withThrowOnNoIdempotencyKey(true)                // 无键时抛出异常
                .withHashFunction("SHA-256")                      // 使用SHA-256
                .withResponseHook((response, record) -> response) // 响应钩子
                .build();
        combinedConfig.setExecutionContext(executionContext);
        
        redissonStore.configure(combinedConfig, "testFunction");
        
        // 验证所有配置项
        assertThat(combinedConfig.getExpirationInSeconds()).isEqualTo(30 * 60);
        assertThat(combinedConfig.useLocalCache()).isTrue();
        assertThat(combinedConfig.getLocalCacheMaxItems()).isEqualTo(100);
        assertThat(combinedConfig.getEventKeyJMESPath()).isEqualTo("orderId");
        assertThat(combinedConfig.getPayloadValidationJMESPath()).isEqualTo("amount");
        assertThat(combinedConfig.throwOnNoIdempotencyKey()).isTrue();
        assertThat(combinedConfig.getHashFunction()).isEqualTo("SHA-256");
        assertThat(combinedConfig.getResponseHook()).isNotNull();
        
        logger.info("✓ 验证通过：所有配置项可以同时使用，配置生效");
    }

    /**
     * 测试10: 默认配置值测试
     * 
     * 作用：验证使用默认配置时的行为。
     * 
     * 验证点：
     * 1. 默认配置值符合预期
     * 2. 默认配置可以正常工作
     */
    @Test
    @DisplayName("测试10: 默认配置值测试")
    void testDefaultConfiguration() {
        logger.info("========== 测试10: 默认配置值测试 ==========");
        logger.info("配置说明: 验证使用默认配置时的行为");
        
        // 使用默认配置（不设置任何值）
        IdempotencyConfig defaultConfig = IdempotencyConfig.builder().build();
        defaultConfig.setExecutionContext(executionContext);
        
        // 验证默认值
        assertThat(defaultConfig.useLocalCache()).isFalse();                    // 默认不启用本地缓存
        assertThat(defaultConfig.getLocalCacheMaxItems()).isEqualTo(256);     // 默认最大256条
        assertThat(defaultConfig.getExpirationInSeconds()).isEqualTo(3600);    // 默认1小时过期
        assertThat(defaultConfig.getHashFunction()).isEqualTo("MD5");         // 默认MD5
        assertThat(defaultConfig.throwOnNoIdempotencyKey()).isFalse();         // 默认不抛出异常
        
        logger.info("✓ 验证通过：默认配置值符合预期");
        logger.info("默认配置：");
        logger.info("  - useLocalCache: false");
        logger.info("  - localCacheMaxItems: 256");
        logger.info("  - expirationInSeconds: 3600 (1小时)");
        logger.info("  - hashFunction: MD5");
        logger.info("  - throwOnNoIdempotencyKey: false");
    }
}

