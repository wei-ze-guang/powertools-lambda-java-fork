package com.wzg.idempotency.config;

import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.BasePersistenceStore;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import com.wzg.idempotency.persistence.RedisPersistenceStore;
import com.wzg.idempotency.Idempotency;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;


/**
 * Spring Boot Auto Configuration for Idempotency module.
 */
@Configuration
@ConditionalOnClass(Idempotency.class)
@EnableConfigurationProperties(IdempotencyProperties.class)
public class IdempotencyAutoConfiguration {
    
    @Bean
    public IdempotencyConfig idempotencyConfig(IdempotencyProperties properties) {
        return buildIdempotencyConfig(properties);
    }
    
    private IdempotencyConfig buildIdempotencyConfig(IdempotencyProperties properties) {
        // 构建 IdempotencyConfig，从 IdempotencyProperties 中读取配置
        
        IdempotencyConfig.Builder builder = IdempotencyConfig.builder()
                // 配置：expirationInSeconds - 幂等性记录的过期时间
                // 从配置文件中读取过期秒数，转换为Duration对象
                .withExpiration(java.time.Duration.ofSeconds(properties.getExpirationSeconds()))
                
                // 配置：useLocalCache - 是否启用本地缓存
                // 从配置文件中读取是否启用本地缓存的设置
                .withUseLocalCache(properties.isUseLocalCache())
                
                // 配置：localCacheMaxItems - 本地缓存的最大条目数
                // 从配置文件中读取缓存最大条目数
                .withLocalCacheMaxItems(properties.getLocalCacheMaxItems());

        // 配置：eventKeyJMESPath - 用于生成幂等性键的JMESPath表达式
        // 如果配置文件中设置了，则使用该表达式；否则使用整个payload生成键
        if (properties.getEventKeyJMESPath() != null) {
            builder.withEventKeyJMESPath(properties.getEventKeyJMESPath());
        }
        
        // 配置：payloadValidationJMESPath - 用于验证载荷一致性的JMESPath表达式
        // 如果配置文件中设置了，则启用载荷验证功能
        if (properties.getPayloadValidationJMESPath() != null) {
            builder.withPayloadValidationJMESPath(properties.getPayloadValidationJMESPath());
        }
        
        // 配置：throwOnNoIdempotencyKey - 无法生成键时是否抛出异常
        // 如果配置文件中设置为true，则启用严格模式
        if (properties.isThrowOnNoIdempotencyKey()) {
            builder.withThrowOnNoIdempotencyKey();
        }

        return builder.build();
    }

    @Bean
    @ConditionalOnMissingBean
    public ExecutionContext executionContext() {
        return new SpringExecutionContext();
    }


    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(StringRedisTemplate.class)
    public StringRedisTemplate stringRedisTemplate(IdempotencyProperties properties) {
        if (properties.getStoreType() == StoreType.REDIS) {
            try {
                IdempotencyProperties.RedisProperties redisProps = properties.getRedis();
                RedisStandaloneConfiguration redisConfig = new RedisStandaloneConfiguration();
                redisConfig.setHostName(redisProps.getHost());
                redisConfig.setPort(redisProps.getPort());
                
                LettuceConnectionFactory connectionFactory = new LettuceConnectionFactory(redisConfig);
                connectionFactory.afterPropertiesSet();
                StringRedisTemplate template = new StringRedisTemplate(connectionFactory);
                template.afterPropertiesSet();
                return template;
            } catch (Exception e) {
                // Fallback to memory if Redis is not available
                // Log warning in production
            }
        }
        return null;
    }

    @Bean
    @ConditionalOnMissingBean
    public BasePersistenceStore persistenceStore(IdempotencyProperties properties, 
                                                   @org.springframework.beans.factory.annotation.Autowired(required = false) 
                                                   StringRedisTemplate stringRedisTemplate) {
        // 如果配置为 Redis 且 StringRedisTemplate 可用，使用 Redis 存储
        if (properties.getStoreType() == StoreType.REDIS && stringRedisTemplate != null) {
            try {
                IdempotencyProperties.RedisProperties redisProps = properties.getRedis();
                return new RedisPersistenceStore(stringRedisTemplate, redisProps.getKeyPrefix());
            } catch (Exception e) {
                // Fallback to memory if Redis is not available
                // Log warning in production
            }
        }
        // 如果配置为 JDBC，JdbcPersistenceStoreConfiguration 会创建 JdbcPersistenceStore Bean
        // 这里只处理 MEMORY 类型或未配置的情况
        if (properties.getStoreType() == StoreType.JDBC) {
            // JDBC 存储由 JdbcPersistenceStoreConfiguration 自动配置
            // 如果到达这里，说明 JDBC 配置失败，使用内存存储作为后备
            return new InMemoryPersistenceStore();
        }
        // 默认使用内存存储（适用于测试或未配置的场景）
        return new InMemoryPersistenceStore();
    }

    public enum StoreType {
        MEMORY, REDIS, JDBC
    }
}
