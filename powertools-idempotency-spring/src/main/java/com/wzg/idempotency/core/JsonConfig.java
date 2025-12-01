package com.wzg.idempotency.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.burt.jmespath.JmesPath;
import io.burt.jmespath.jackson.JacksonRuntime;

/**
 * JSON configuration utility for serialization and JMESPath operations.
 */
public class JsonConfig {
    private static final JsonConfig INSTANCE = new JsonConfig();
    private final ObjectMapper objectMapper;
    private final JmesPath<JsonNode> jmesPath;

    private JsonConfig() {
        this.objectMapper = new ObjectMapper();
        this.jmesPath = new JacksonRuntime();
    }

    public static JsonConfig get() {
        return INSTANCE;
    }

    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    public JmesPath<JsonNode> getJmesPath() {
        return jmesPath;
    }

    public static <T> TypeReference<T> toTypeReference(Class<T> clazz) {
        return new TypeReference<T>() {
            @Override
            public java.lang.reflect.Type getType() {
                return clazz;
            }
        };
    }
}
