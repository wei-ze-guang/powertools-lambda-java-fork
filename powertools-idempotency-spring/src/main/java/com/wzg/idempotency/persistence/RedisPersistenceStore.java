package com.wzg.idempotency.persistence;

import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;

/**
 * Redis implementation of PersistenceStore using Spring Data Redis.
 * Requires Spring Data Redis to be configured.
 */
public class RedisPersistenceStore extends BasePersistenceStore {
    private static final Logger LOG = LoggerFactory.getLogger(RedisPersistenceStore.class);
    
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String keyPrefix;
    private final DefaultRedisScript<String> putRecordScript;

    public RedisPersistenceStore(StringRedisTemplate redisTemplate) {
        this(redisTemplate, "idempotency:");
    }

    public RedisPersistenceStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.objectMapper = new ObjectMapper();
        this.putRecordScript = loadPutRecordScript();
    }

    private DefaultRedisScript<String> loadPutRecordScript() {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setResultType(String.class);
        try {
            ClassPathResource resource = new ClassPathResource("redis-put-record.lua");
            String scriptContent = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            script.setScriptText(scriptContent);
        } catch (IOException e) {
            LOG.error("Failed to load Redis Lua script", e);
            throw new RuntimeException("Failed to load Redis Lua script", e);
        }
        return script;
    }

    @Override
    public DataRecord getRecord(String idempotencyKey) throws IdempotencyItemNotFoundException {
        String key = keyPrefix + idempotencyKey;
        String data = redisTemplate.opsForValue().get(key);
        if (data == null) {
            throw new IdempotencyItemNotFoundException(idempotencyKey);
        }
        return deserialize(data);
    }

    @Override
    public void putRecord(DataRecord record, Instant now) throws IdempotencyItemAlreadyExistsException {
        String key = keyPrefix + record.getIdempotencyKey();
        String serialized = serialize(record);
        long ttl = record.getExpiryTimestamp() - now.getEpochSecond();
        long currentTimestamp = now.getEpochSecond();
        
        // Use Lua script for atomic operation
        // Script returns:
        //   "OK" - key was set successfully (new key or expired key was overwritten)
        //   "EXISTS:<json>" - key exists and is not expired
        String result = redisTemplate.execute(
                putRecordScript,
                Collections.singletonList(key),
                serialized,
                String.valueOf(ttl > 0 ? ttl : 0),
                String.valueOf(currentTimestamp)
        );
        
        if (result == null) {
            LOG.warn("Lua script returned null, treating as success");
            return;
        }
        
        if ("OK".equals(result)) {
            // Key was set successfully (either new key or expired key was overwritten)
            return;
        }
        
        // Handle EXISTS case - record exists and is not expired
        if (result.startsWith("EXISTS:")) {
            String existingData = result.substring(7); // Remove "EXISTS:" prefix
            try {
                DataRecord existing = deserialize(existingData);
                throw new IdempotencyItemAlreadyExistsException("Record already exists", null, existing);
            } catch (IdempotencyItemAlreadyExistsException e) {
                throw e;
            } catch (Exception e) {
                LOG.error("Failed to deserialize existing record from Lua script result", e);
                throw new IdempotencyItemAlreadyExistsException("Record already exists but failed to deserialize", null, null);
            }
        }
        
        // Unknown result, log warning but treat as success
        LOG.warn("Unexpected Lua script result: {}, treating as success", result);
    }

    @Override
    public void updateRecord(DataRecord record) {
        String key = keyPrefix + record.getIdempotencyKey();
        String serialized = serialize(record);
        long ttl = record.getExpiryTimestamp() - Instant.now().getEpochSecond();
        if (ttl > 0) {
            redisTemplate.opsForValue().set(key, serialized, Duration.ofSeconds(ttl));
        } else {
            redisTemplate.opsForValue().set(key, serialized);
        }
    }

    @Override
    public void deleteRecord(String idempotencyKey) {
        String key = keyPrefix + idempotencyKey;
        redisTemplate.delete(key);
    }

    private String serialize(DataRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize DataRecord", e);
        }
    }

    private DataRecord deserialize(String data) {
        try {
            return objectMapper.readValue(data, DataRecord.class);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize DataRecord", e);
        }
    }
}
