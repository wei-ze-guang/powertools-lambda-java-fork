package com.wzg.idempotency.config;

import com.wzg.idempotency.Idempotency;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.persistence.BasePersistenceStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.stereotype.Component;

/**
 * Initialize Idempotency module after Spring context is ready.
 */
@Component
@ConditionalOnBean({IdempotencyConfig.class, BasePersistenceStore.class, ExecutionContext.class})
public class IdempotencyInitializer implements ApplicationListener<ContextRefreshedEvent> {

    @Autowired
    private IdempotencyConfig idempotencyConfig;

    @Autowired
    private BasePersistenceStore persistenceStore;

    @Autowired
    private ExecutionContext executionContext;

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        // Register execution context before configuring the singleton so startup-thread callers see it too.
        idempotencyConfig.setExecutionContext(executionContext);

        // Initialize Idempotency singleton
        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(idempotencyConfig)
                .configure();
    }
}
