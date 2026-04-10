package com.wzg.idempotency.config;

import com.wzg.idempotency.persistence.RedisPersistenceStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis persistence store auto-configuration.
 *
 * <p>This module does not create Redis clients. The host application should
 * provide {@link StringRedisTemplate}, typically via spring-boot-starter-data-redis.</p>
 */
@Configuration
@ConditionalOnClass({StringRedisTemplate.class, RedisPersistenceStore.class})
@ConditionalOnBean(StringRedisTemplate.class)
@ConditionalOnProperty(name = "idempotency.store-type", havingValue = "REDIS", matchIfMissing = false)
public class RedisPersistenceStoreConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public RedisPersistenceStore redisPersistenceStore(StringRedisTemplate stringRedisTemplate,
                                                       IdempotencyProperties properties) {
        return new RedisPersistenceStore(stringRedisTemplate, properties.getRedis().getKeyPrefix());
    }
}
