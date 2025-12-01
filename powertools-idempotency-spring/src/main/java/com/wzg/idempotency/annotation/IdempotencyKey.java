package com.wzg.idempotency.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * @IdempotencyKey is used to signal that a method parameter is used as a key for idempotency.
 * Must be used in conjunction with the @Idempotent annotation.
 * 
 * Example:
 * <pre>
 *     @Idempotent
 *     private MyObject subMethod(String param1, @IdempotencyKey String param2) {
 *         // ...
 *         return something;
 *     }
 * </pre>
 * 
 * Note: This annotation is not needed when the method only has one parameter.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.PARAMETER)
public @interface IdempotencyKey {
}
