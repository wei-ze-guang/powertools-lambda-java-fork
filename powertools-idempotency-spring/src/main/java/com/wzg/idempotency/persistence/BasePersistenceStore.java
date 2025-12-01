package com.wzg.idempotency.persistence;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.JsonConfig;
import com.wzg.idempotency.core.LRUCache;
import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import com.wzg.idempotency.exception.IdempotencyKeyException;
import com.wzg.idempotency.exception.IdempotencyValidationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectWriter;
import io.burt.jmespath.Expression;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Base persistence layer implementation.
 * Extends this class to use your own implementation (Redis, JDBC, etc.)
 */
public abstract class BasePersistenceStore implements PersistenceStore {

    private static final Logger LOG = LoggerFactory.getLogger(BasePersistenceStore.class);
    protected boolean payloadValidationEnabled = false;
    private String functionName = "";
    private boolean configured = false;
    private long expirationInSeconds = 60 * 60L; // 1 hour default
    private boolean useLocalCache = false;
    private LRUCache<String, DataRecord> cache;
    private String eventKeyJMESPath;
    private Expression<JsonNode> eventKeyCompiledJMESPath;
    private Expression<JsonNode> validationKeyJMESPath;
    private boolean throwOnNoIdempotencyKey = false;
    private String hashFunctionName;

    /**
     * Initialize the base persistence layer from the configuration settings
     *
     * @param config       Idempotency configuration settings
     * @param functionName The name of the function being decorated
     */
    public void configure(IdempotencyConfig config, String functionName) {
        ExecutionContext executionContext = config.getExecutionContext();
        this.functionName = executionContext != null ? executionContext.getFunctionName() : "defaultService";
        if (functionName != null && !functionName.isEmpty()) {
            this.functionName += "." + functionName;
        }

        if (configured) {
            return;
        }

        // 配置：eventKeyJMESPath - 用于生成幂等性键的JMESPath表达式
        // 如果设置了，只使用指定字段生成键；如果为null，使用整个payload生成键
        eventKeyJMESPath = config.getEventKeyJMESPath();
        if (eventKeyJMESPath != null) {
            // 编译JMESPath表达式，提高后续查询性能
            eventKeyCompiledJMESPath = JsonConfig.get().getJmesPath().compile(eventKeyJMESPath);
        }
        
        // 配置：payloadValidationJMESPath - 用于验证载荷一致性的JMESPath表达式
        // 如果设置了，会验证相同键的请求载荷是否一致，防止恶意请求
        if (config.getPayloadValidationJMESPath() != null) {
            validationKeyJMESPath = JsonConfig.get().getJmesPath().compile(config.getPayloadValidationJMESPath());
            payloadValidationEnabled = true;  // 启用载荷验证功能
        }
        
        // 配置：throwOnNoIdempotencyKey - 无法生成键时是否抛出异常
        // true：严格模式，配置错误会立即报错；false：宽松模式，静默处理
        throwOnNoIdempotencyKey = config.throwOnNoIdempotencyKey();

        // 配置：useLocalCache - 是否启用本地缓存
        // true：启用本地LRU缓存，提高性能但占用内存；false：禁用，每次都访问持久化存储
        useLocalCache = config.useLocalCache();
        if (useLocalCache) {
            // 配置：localCacheMaxItems - 本地缓存的最大条目数
            // 控制缓存大小，防止内存溢出
            cache = new LRUCache<>(config.getLocalCacheMaxItems());
        }
        
        // 配置：expirationInSeconds - 幂等性记录的过期时间（秒）
        // 超过这个时间后，记录会被清理或视为过期，允许重新处理
        expirationInSeconds = config.getExpirationInSeconds();
        
        // 配置：hashFunction - 用于生成哈希值的哈希算法名称
        // 将payload转换为固定长度的哈希值，用于生成幂等性键
        hashFunctionName = config.getHashFunction();
        configured = true;
    }

    public void saveSuccess(JsonNode data, Object result, Instant now) {
        ObjectWriter writer = JsonConfig.get().getObjectMapper().writer();
        try {
            String responseJson;
            if (result instanceof String) {
                responseJson = (String) result;
            } else {
                responseJson = writer.writeValueAsString(result);
            }
            Optional<String> hashedIdempotencyKey = getHashedIdempotencyKey(data);
            if (!hashedIdempotencyKey.isPresent()) {
                return;
            }
            DataRecord dataRecord = new DataRecord(
                    hashedIdempotencyKey.get(),
                    DataRecord.Status.COMPLETED,
                    getExpiryEpochSecond(now),
                    responseJson,
                    getHashedPayload(data));
            LOG.debug("Function successfully executed. Saving record to persistence store with idempotency key: {}",
                    dataRecord.getIdempotencyKey());
            updateRecord(dataRecord);
            saveToCache(dataRecord);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Error while serializing the response", e);
        }
    }

    public void saveInProgress(JsonNode data, Instant now, OptionalInt remainingTimeInMs)
            throws IdempotencyItemAlreadyExistsException {
        Optional<String> hashedIdempotencyKey = getHashedIdempotencyKey(data);
        if (!hashedIdempotencyKey.isPresent()) {
            return;
        }

        String idempotencyKey = hashedIdempotencyKey.get();
        if (retrieveFromCache(idempotencyKey, now) != null) {
            throw new IdempotencyItemAlreadyExistsException();
        }

        OptionalLong inProgressExpirationMsTimestamp = OptionalLong.empty();
        if (remainingTimeInMs.isPresent()) {
            inProgressExpirationMsTimestamp = OptionalLong
                    .of(now.plus(remainingTimeInMs.getAsInt(), ChronoUnit.MILLIS).toEpochMilli());
        }

        DataRecord dataRecord = new DataRecord(
                idempotencyKey,
                DataRecord.Status.INPROGRESS,
                getExpiryEpochSecond(now),
                null,
                getHashedPayload(data),
                inProgressExpirationMsTimestamp);
        LOG.debug("saving in progress record for idempotency key: {}", dataRecord.getIdempotencyKey());

        try {
            putRecord(dataRecord, now);
        } catch (IdempotencyItemAlreadyExistsException iaee) {
            Optional<DataRecord> dr = iaee.getDataRecord();
            if (dr.isPresent()) {
                validatePayload(data, dr.get());
            }
            throw iaee;
        }
    }

    public void deleteRecord(JsonNode data, Throwable throwable) {
        Optional<String> hashedIdempotencyKey = getHashedIdempotencyKey(data);
        if (!hashedIdempotencyKey.isPresent()) {
            return;
        }

        String idemPotencyKey = hashedIdempotencyKey.get();
        LOG.debug("Function raised an exception {}. " +
                "Clearing in progress record in persistence store for idempotency key: {}",
                throwable.getClass(),
                idemPotencyKey);

        deleteRecord(idemPotencyKey);
        deleteFromCache(idemPotencyKey);
    }

    public DataRecord getRecord(JsonNode data, Instant now)
            throws IdempotencyValidationException, IdempotencyItemNotFoundException {
        Optional<String> hashedIdempotencyKey = getHashedIdempotencyKey(data);
        if (!hashedIdempotencyKey.isPresent()) {
            return null;
        }

        String idemPotencyKey = hashedIdempotencyKey.get();
        DataRecord cachedRecord = retrieveFromCache(idemPotencyKey, now);
        if (cachedRecord != null) {
            LOG.debug("Idempotency record found in cache with idempotency key: {}", idemPotencyKey);
            validatePayload(data, cachedRecord);
            return cachedRecord;
        }

        DataRecord dataRecord = getRecord(idemPotencyKey);
        saveToCache(dataRecord);
        validatePayload(data, dataRecord);
        return dataRecord;
    }

    private Optional<String> getHashedIdempotencyKey(JsonNode data) {
        JsonNode node = data;

        if (eventKeyJMESPath != null) {
            node = eventKeyCompiledJMESPath.search(data);
        }

        if (isMissingIdemPotencyKey(node)) {
            if (throwOnNoIdempotencyKey) {
                throw new IdempotencyKeyException("No data found to create a hashed idempotency key");
            } else {
                LOG.warn("No data found to create a hashed idempotency key. JMESPath: {}", eventKeyJMESPath);
                return Optional.empty();
            }
        }

        String hash = generateHash(node);
        hash = functionName + "#" + hash;
        return Optional.of(hash);
    }

    private boolean isMissingIdemPotencyKey(JsonNode data) {
        if (data.isContainerNode()) {
            Stream<JsonNode> stream = StreamSupport.stream(
                    Spliterators.spliteratorUnknownSize(data.elements(), Spliterator.ORDERED),
                    false);
            return stream.allMatch(JsonNode::isNull);
        }
        return data.isNull();
    }

    private String getHashedPayload(JsonNode data) {
        if (!payloadValidationEnabled) {
            return "";
        }
        JsonNode object = validationKeyJMESPath.search(data);
        return generateHash(object);
    }

    String generateHash(JsonNode data) {
        Object node;
        if (data.isContainerNode()) {
            node = data.toString();
        } else if (data.isTextual()) {
            node = data.asText();
        } else if (data.isInt()) {
            node = data.asInt();
        } else if (data.isLong()) {
            node = data.asLong();
        } else if (data.isDouble()) {
            node = data.asDouble();
        } else if (data.isFloat()) {
            node = data.floatValue();
        } else if (data.isBigInteger()) {
            node = data.bigIntegerValue();
        } else if (data.isBigDecimal()) {
            node = data.decimalValue();
        } else if (data.isBoolean()) {
            node = data.asBoolean();
        } else {
            node = data;
        }

        MessageDigest hashAlgorithm = getHashAlgorithm();
        byte[] digest = hashAlgorithm.digest(node.toString().getBytes(StandardCharsets.UTF_8));
        return String.format("%032x", new BigInteger(1, digest));
    }

    /**
     * 获取哈希算法实例
     * 
     * 使用配置的 hashFunction（哈希算法名称）来创建MessageDigest实例
     * 如果指定的算法不存在，会回退到MD5
     * 
     * 哈希算法的作用：将payload转换为固定长度的哈希值，用于生成幂等性键
     * - MD5：速度快，但安全性较低（可能碰撞）
     * - SHA-256：安全性高，但速度稍慢
     * 
     * 注意：一旦设置了哈希算法，不要轻易改变，否则会导致键不一致
     */
    @SuppressWarnings("java:S4790")
    private MessageDigest getHashAlgorithm() {
        MessageDigest hashAlgorithm;
        try {
            // 使用配置的 hashFunction 创建哈希算法实例
            hashAlgorithm = MessageDigest.getInstance(hashFunctionName);
        } catch (NoSuchAlgorithmException e) {
            LOG.warn("Error instantiating {} hash function, trying with MD5", hashFunctionName);
            try {
                // 如果配置的算法不存在，回退到MD5
                hashAlgorithm = MessageDigest.getInstance("MD5");
            } catch (NoSuchAlgorithmException ex) {
                throw new RuntimeException("Unable to instantiate MD5 digest", ex);
            }
        }
        return hashAlgorithm;
    }

    /**
     * 验证载荷一致性
     * 
     * 使用配置的 payloadValidationJMESPath 来验证请求载荷是否与已存储的记录一致
     * 如果启用了载荷验证（payloadValidationEnabled），会检查相同键的请求载荷是否一致
     * 如果不一致，会抛出IdempotencyValidationException，防止恶意请求
     */
    private void validatePayload(JsonNode data, DataRecord dataRecord) throws IdempotencyValidationException {
        // 检查是否启用了载荷验证（payloadValidationJMESPath配置）
        if (payloadValidationEnabled) {
            String dataHash = getHashedPayload(data);
            if (!isEqual(dataRecord.getPayloadHash(), dataHash)) {
                // 载荷不一致，抛出异常（防止相同键但不同内容的请求被误判为重复）
                throw new IdempotencyValidationException("Payload does not match stored record for this event key");
            }
        }
    }

    /**
     * 计算记录的过期时间戳（秒）
     * 
     * 使用配置的 expirationInSeconds（过期时间）来计算记录的过期时间
     * 如果过期时间设置得太短，记录会很快过期，可能导致重复处理
     * 如果过期时间设置得太长，会占用存储空间，且可能阻止合法的重复请求
     */
    private long getExpiryEpochSecond(Instant now) {
        // 使用配置的 expirationInSeconds 计算过期时间
        return now.plus(expirationInSeconds, ChronoUnit.SECONDS).getEpochSecond();
    }

    /**
     * 保存记录到本地缓存
     * 
     * 使用配置的 useLocalCache 和 localCacheMaxItems
     * 如果启用了本地缓存，会将记录保存到LRU缓存中，提高后续访问速度
     */
    private void saveToCache(DataRecord dataRecord) {
        // 检查是否启用了本地缓存（useLocalCache配置）
        if (!useLocalCache) {
            return;
        }
        // INPROGRESS状态的记录不缓存，因为可能很快会更新
        if (dataRecord.getStatus().equals(DataRecord.Status.INPROGRESS)) {
            return;
        }
        // 保存到LRU缓存，缓存大小由 localCacheMaxItems 配置控制
        cache.put(dataRecord.getIdempotencyKey(), dataRecord);
    }

    private DataRecord retrieveFromCache(String idempotencyKey, Instant now) {
        if (!useLocalCache) {
            return null;
        }

        DataRecord dataRecord = cache.get(idempotencyKey);
        if (dataRecord != null) {
            if (!dataRecord.isExpired(now)) {
                return dataRecord;
            }
            LOG.debug("Removing expired local cache record for idempotency key: {}", idempotencyKey);
            deleteFromCache(idempotencyKey);
        }
        return null;
    }

    private void deleteFromCache(String idempotencyKey) {
        if (!useLocalCache) {
            return;
        }
        cache.remove(idempotencyKey);
    }

    void configure(IdempotencyConfig config, String functionName, LRUCache<String, DataRecord> cache) {
        this.configure(config, functionName);
        this.cache = cache;
    }

    private static boolean isEqual(String dataRecordPayload, String dataHash) {
        if (dataHash != null && dataRecordPayload != null) {
            return dataHash.length() == dataRecordPayload.length() && dataHash.equals(dataRecordPayload);
        } else {
            return false;
        }
    }
}
