package com.wzg.idempotency.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Idempotency module.
 */
@ConfigurationProperties(prefix = "idempotency")
public class IdempotencyProperties {
    private boolean enabled = true;
    private IdempotencyAutoConfiguration.StoreType storeType = IdempotencyAutoConfiguration.StoreType.MEMORY;
    private long expirationSeconds = 3600;
    private boolean useLocalCache = false;
    private int localCacheMaxItems = 256;
    private String eventKeyJMESPath;
    private String payloadValidationJMESPath;
    private boolean throwOnNoIdempotencyKey = false;
    private RedisProperties redis = new RedisProperties();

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

    public static class RedisProperties {
        private String host = "localhost";
        private int port = 6379;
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
}
