package com.wzg.idempotency.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Idempotency module.
 *
 * <p>对应 Spring Boot 配置前缀：{@code idempotency.*}</p>
 * <p>示例：</p>
 * <pre>{@code
 * idempotency:
 *   enabled: true
 *   store-type: JDBC
 * }</pre>
 */
@ConfigurationProperties(prefix = "idempotency")
public class IdempotencyProperties {
    /**
     * 是否启用幂等性功能。
     * <p>配置项：{@code idempotency.enabled}，默认 {@code true}。</p>
     */
    private boolean enabled = true;

    /**
     * 幂等性存储类型。
     * <p>配置项：{@code idempotency.store-type}，可选：MEMORY、REDIS、JDBC，默认 {@code MEMORY}。</p>
     */
    private IdempotencyAutoConfiguration.StoreType storeType = IdempotencyAutoConfiguration.StoreType.MEMORY;

    /**
     * 幂等记录过期时间（秒）。
     * <p>配置项：{@code idempotency.expiration-seconds}，默认 {@code 3600}。</p>
     */
    private long expirationSeconds = 3600;

    /**
     * 是否启用本地 LRU 缓存。
     * <p>配置项：{@code idempotency.use-local-cache}，默认 {@code false}。</p>
     */
    private boolean useLocalCache = false;

    /**
     * 本地缓存最大条目数，仅在启用本地缓存时生效。
     * <p>配置项：{@code idempotency.local-cache-max-items}，默认 {@code 256}。</p>
     */
    private int localCacheMaxItems = 256;

    /**
     * 用于生成幂等性键的 JMESPath 表达式。
     * <p>配置项：{@code idempotency.event-key-jmes-path}，默认 {@code null}（使用整个 payload）。</p>
     */
    private String eventKeyJMESPath;

    /**
     * 用于验证 payload 一致性的 JMESPath 表达式。
     * <p>配置项：{@code idempotency.payload-validation-jmes-path}，默认 {@code null}（不做 payload 校验）。</p>
     */
    private String payloadValidationJMESPath;
    
    /**
     * 当无法生成幂等性键时是否抛出异常
     * 
     * <p><strong>默认值：</strong>false（宽松模式）</p>
     * 
     * <h3>配置说明：</h3>
     * 
     * <h4>true（严格模式）：</h4>
     * <ul>
     *   <li><strong>行为：</strong>如果无法生成幂等性键，立即抛出 {@link com.wzg.idempotency.exception.IdempotencyKeyException}</li>
     *   <li><strong>优点：</strong>
     *       <ul>
     *         <li>可以及时发现配置错误或数据问题</li>
     *         <li>确保幂等性功能正常工作，不会因为配置错误而失效</li>
     *         <li>强制开发者正确使用幂等性功能</li>
     *       </ul>
     *   </li>
     *   <li><strong>缺点：</strong>
     *       <ul>
     *         <li>如果配置错误，会导致请求失败（抛出异常）</li>
     *         <li>需要确保 payload 格式正确且包含必要的字段</li>
     *       </ul>
     *   </li>
     *   <li><strong>适用场景：</strong>
     *       <ul>
     *         <li>✅ 生产环境（推荐）</li>
     *         <li>✅ 需要严格保证幂等性的场景</li>
     *         <li>✅ 希望及时发现配置错误的场景</li>
     *       </ul>
     *   </li>
     * </ul>
     * 
     * <h4>false（宽松模式，默认）：</h4>
     * <ul>
     *   <li><strong>行为：</strong>如果无法生成幂等性键，记录警告日志，返回空 Optional，幂等性功能被跳过，函数正常执行</li>
     *   <li><strong>优点：</strong>
     *       <ul>
     *         <li>即使配置错误，请求也不会失败，可以正常执行</li>
     *         <li>适合开发环境，方便调试和测试</li>
     *         <li>对 payload 格式要求不严格</li>
     *       </ul>
     *   </li>
     *   <li><strong>缺点：</strong>
     *       <ul>
     *         <li>配置错误时不会立即发现，可能导致幂等性功能失效</li>
     *         <li>无法生成键时，失去幂等性保护，可能导致重复执行</li>
     *         <li>问题可能在生产环境才暴露</li>
     *       </ul>
     *   </li>
     *   <li><strong>适用场景：</strong>
     *       <ul>
     *         <li>✅ 开发/测试环境</li>
     *         <li>✅ 对幂等性要求不严格的场景</li>
     *         <li>✅ 需要容忍配置错误的场景</li>
     *       </ul>
     *   </li>
     * </ul>
     * 
     * <h3>无法生成键的情况：</h3>
     * <ul>
     *   <li>payload 为 null 或空</li>
     *   <li>eventKeyJMESPath 指定的字段不存在或为 null</li>
     *   <li>提取的字段值为 null</li>
     *   <li>JMESPath 表达式执行结果为空或无效</li>
     * </ul>
     * 
     * <h3>配置示例：</h3>
     * 
     * <h4>方式1：通过 application.yml 配置</h4>
     * <pre>{@code
     * # 严格模式（推荐生产环境）
     * idempotency:
     *   throw-on-no-idempotency-key: true
     * 
     * # 宽松模式（默认，适合开发环境）
     * idempotency:
     *   throw-on-no-idempotency-key: false
     * }</pre>
     * 
     * <h4>方式2：通过代码配置</h4>
     * <pre>{@code
     * // 严格模式
     * IdempotencyConfig config = IdempotencyConfig.builder()
     *     .withThrowOnNoIdempotencyKey(true)
     *     .build();
     * 
     * // 宽松模式（默认）
     * IdempotencyConfig config = IdempotencyConfig.builder()
     *     .withThrowOnNoIdempotencyKey(false)  // 或省略
     *     .build();
     * }</pre>
     * 
     * <h3>实际效果对比：</h3>
     * 
     * <h4>场景1：payload 为 null</h4>
     * <pre>{@code
     * @Idempotent
     * public String processOrder(OrderRequest request) {
     *     // request 为 null
     * }
     * 
     * // throwOnNoIdempotencyKey = true：
     * //   → 抛出 IdempotencyKeyException: "No data found to create a hashed idempotency key"
     * //   → 请求失败，不会执行方法
     * 
     * // throwOnNoIdempotencyKey = false：
     * //   → 记录警告日志: "No data found to create a hashed idempotency key. JMESPath: null"
     * //   → 幂等性功能被跳过，方法正常执行
     * }</pre>
     * 
     * <h4>场景2：eventKeyJMESPath 指定的字段不存在</h4>
     * <pre>{@code
     * // 配置：eventKeyJMESPath = "orderId"
     * // payload: {"userId": "123", "amount": 100.0}  // 没有 orderId 字段
     * 
     * // throwOnNoIdempotencyKey = true：
     * //   → 抛出 IdempotencyKeyException: "No data found to create a hashed idempotency key"
     * //   → 请求失败，不会执行方法
     * 
     * // throwOnNoIdempotencyKey = false：
     * //   → 记录警告日志: "No data found to create a hashed idempotency key. JMESPath: orderId"
     * //   → 幂等性功能被跳过，方法正常执行
     * }</pre>
     * 
     * <h3>注意事项：</h3>
     * <ul>
     *   <li><strong>生产环境建议设置为 true：</strong>可以及时发现配置错误，确保幂等性功能正常工作</li>
     *   <li><strong>开发环境可以设置为 false：</strong>方便调试，即使配置错误也不会导致请求失败</li>
     *   <li><strong>如果设置为 false：</strong>无法生成键时幂等性功能会被跳过，可能导致重复执行，失去幂等性保护</li>
     *   <li><strong>配置检查：</strong>建议在应用启动时检查配置，确保 eventKeyJMESPath 配置正确</li>
     * </ul>
     * 
     * @see com.wzg.idempotency.config.IdempotencyConfig#throwOnNoIdempotencyKey()
     * @see com.wzg.idempotency.exception.IdempotencyKeyException
     */
    private boolean throwOnNoIdempotencyKey = false;
    /**
     * Redis 存储相关配置，对应前缀：{@code idempotency.redis.*}
     */
    private RedisProperties redis = new RedisProperties();
    /**
     * JDBC 存储相关配置，对应前缀：{@code idempotency.jdbc.*}
     */
    private JdbcProperties jdbc = new JdbcProperties();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public IdempotencyAutoConfiguration.StoreType getStoreType() {
        return storeType;
    }

    public void setStoreType(IdempotencyAutoConfiguration.StoreType storeType) {
        this.storeType = storeType;
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    public void setExpirationSeconds(long expirationSeconds) {
        this.expirationSeconds = expirationSeconds;
    }

    public boolean isUseLocalCache() {
        return useLocalCache;
    }

    public void setUseLocalCache(boolean useLocalCache) {
        this.useLocalCache = useLocalCache;
    }

    public int getLocalCacheMaxItems() {
        return localCacheMaxItems;
    }

    public void setLocalCacheMaxItems(int localCacheMaxItems) {
        this.localCacheMaxItems = localCacheMaxItems;
    }

    public String getEventKeyJMESPath() {
        return eventKeyJMESPath;
    }

    public void setEventKeyJMESPath(String eventKeyJMESPath) {
        this.eventKeyJMESPath = eventKeyJMESPath;
    }

    public String getPayloadValidationJMESPath() {
        return payloadValidationJMESPath;
    }

    public void setPayloadValidationJMESPath(String payloadValidationJMESPath) {
        this.payloadValidationJMESPath = payloadValidationJMESPath;
    }

    public boolean isThrowOnNoIdempotencyKey() {
        return throwOnNoIdempotencyKey;
    }

    public void setThrowOnNoIdempotencyKey(boolean throwOnNoIdempotencyKey) {
        this.throwOnNoIdempotencyKey = throwOnNoIdempotencyKey;
    }

    public RedisProperties getRedis() {
        return redis;
    }

    public void setRedis(RedisProperties redis) {
        this.redis = redis;
    }

    /**
     * Redis 存储配置。
     */
    public static class RedisProperties {
        /**
         * Redis 服务器主机名。
         * <p>配置项：{@code idempotency.redis.host}，默认 {@code localhost}。</p>
         */
        private String host = "localhost";
        /**
         * Redis 服务器端口。
         * <p>配置项：{@code idempotency.redis.port}，默认 {@code 6379}。</p>
         */
        private int port = 6379;
        /**
         * 幂等性键在 Redis 中使用的前缀。
         * <p>配置项：{@code idempotency.redis.key-prefix}，默认 {@code idempotency:}。</p>
         */
        private String keyPrefix = "idempotency:";

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getKeyPrefix() {
            return keyPrefix;
        }

        public void setKeyPrefix(String keyPrefix) {
            this.keyPrefix = keyPrefix;
        }
    }

    public JdbcProperties getJdbc() {
        return jdbc;
    }

    public void setJdbc(JdbcProperties jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * JDBC 存储配置。
     */
    public static class JdbcProperties {
        /**
         * 存储幂等记录的数据库表名。
         * <p>配置项：{@code idempotency.jdbc.table-name}，默认 {@code idempotency_records}。</p>
         */
        private String tableName = "idempotency_records";

        public String getTableName() {
            return tableName;
        }

        public void setTableName(String tableName) {
            this.tableName = tableName;
        }
    }
}
