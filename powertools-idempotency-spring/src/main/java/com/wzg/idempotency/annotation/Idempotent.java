package com.wzg.idempotency.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * @Idempotent is used to signal that the annotated method is idempotent.
 * Calling this method one or multiple times with the same parameter will always return the same result.
 * 
 * Example:
 * <pre>
 *     @Idempotent
 *     public String processOrder(OrderRequest request) {
 *         // ...
 *         return result;
 *     }
 * </pre>
 * 
 * It can also be placed on another method. In that case you may need to use the @IdempotencyKey annotation.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Idempotent {
}
