package com.wzg.idempotency.core;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.OptionalInt;

/**
 * Spring Boot implementation of ExecutionContext.
 */
@Component
public class SpringExecutionContext implements ExecutionContext {
    
    @Value("${spring.application.name:default-service}")
    private String applicationName;
    
    @Override
    public OptionalInt getRemainingTimeInMillis() {
        // In Spring Boot, we don't have a built-in timeout mechanism like Lambda
        // Return empty to disable timeout checking, or implement custom timeout logic
        return OptionalInt.empty();
    }
    
    @Override
    public String getFunctionName() {
        return applicationName;
    }
}
