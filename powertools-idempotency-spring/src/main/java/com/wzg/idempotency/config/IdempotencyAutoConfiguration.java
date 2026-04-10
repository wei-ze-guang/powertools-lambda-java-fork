package com.wzg.idempotency.config;

import com.wzg.idempotency.Idempotency;
import com.wzg.idempotency.aspect.IdempotentAspect;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.BasePersistenceStore;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;


/**
 * Spring Boot Auto Configuration for Idempotency module.
 */
@Configuration
@ConditionalOnClass(Idempotency.class)
@ConditionalOnProperty(prefix = "idempotency", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(IdempotencyProperties.class)
@EnableAspectJAutoProxy(proxyTargetClass = true)
public class IdempotencyAutoConfiguration {
    
    @Bean
    @ConditionalOnMissingBean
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
    public IdempotentAspect idempotentAspect() {
        return new IdempotentAspect();
    }

    @Bean
    @ConditionalOnMissingBean
    public IdempotencyInitializer idempotencyInitializer() {
        return new IdempotencyInitializer();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "idempotency", name = "store-type", havingValue = "MEMORY", matchIfMissing = true)
    public BasePersistenceStore inMemoryPersistenceStore() {
        return new InMemoryPersistenceStore();
    }

    public enum StoreType {
        MEMORY, REDIS, JDBC
    }
}
