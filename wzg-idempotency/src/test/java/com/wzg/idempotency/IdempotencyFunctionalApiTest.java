package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyFunctionalApiTest {

    @Test
    void returnsCachedResultForRepeatedKeyWithoutFrameworkAnnotations() {
        
        Idempotency.config()
                .withPersistenceStore(new InMemoryPersistenceStore())
                .withConfig(IdempotencyConfig.builder()
                        .withExpiration(Duration.ofMinutes(5))
                        .build())
                .configure();

        AtomicInteger calls = new AtomicInteger();

        Map<String, String> key = Map.of("orderId", "order-1001");

        String first = Idempotency.makeIdempotent(
                "createOrder",
                key,
                () -> "created-" + calls.incrementAndGet(),
                String.class);

        String second = Idempotency.makeIdempotent(
                "createOrder",
                key,
                () -> "created-" + calls.incrementAndGet(),
                String.class);

        assertThat(first).isEqualTo("created-1");
        assertThat(second).isEqualTo("created-1");
        assertThat(calls).hasValue(1);
    }

    @Test
    void configBuilderDoesNotExposeExpressionBasedKeySelection() {
        assertThat(Arrays.stream(IdempotencyConfig.Builder.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.contains("JMESPath")))
                .isEmpty();
    }
}
