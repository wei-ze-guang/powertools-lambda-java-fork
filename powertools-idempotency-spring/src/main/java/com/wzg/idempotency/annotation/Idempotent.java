package com.wzg.idempotency.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * @Idempotent is used to signal that the annotated method is idempotent.
 * Calling this method one or multiple times with the same parameter will always return the same result.
 *
 * <p>Example:</p>
 * <pre>
 *     @Idempotent
 *     public String processOrder(OrderRequest request) {
 *         // ...
 *         return result;
 *     }
 * </pre>
 *
 * <p>It can also be placed on another method. In that case you may need to use the @IdempotencyKey annotation.</p>
 *
 * <p>Since Spring Boot integration, this annotation also supports a lightweight Spring Expression Language (SpEL)
 * based key customization via {@link #keyExpression()}:</p>
 * <pre>
 *     // 单参数：直接从 payload 中取字段
 *     @Idempotent(keyExpression = "#request.orderId")
 *     public OrderResponse createOrder(OrderRequest request) { ... }
 *
 *     // 多参数：组合多个参数生成键
 *     @Idempotent(keyExpression = "#paymentId + ':' + #request.userId")
 *     public PaymentResponse pay(PaymentRequest request, String paymentId) { ... }
 * </pre>
 *
 * <p>优先级：</p>
 * <ol>
 *     <li>如果 keyExpression 非空，则使用 SpEL 计算出的字符串作为幂等性原始键</li>
 *     <li>否则，若存在 {@code @IdempotencyKey} 标记的参数，则使用该参数作为 payload</li>
 *     <li>否则，使用全局 JMESPath（eventKeyJMESPath）或整个 payload 生成键</li>
 * </ol>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Idempotent {
    /**
     * Spring Expression Language (SpEL) expression used to derive the idempotency key
     * from method parameters.
     *
     * <p>Supported patterns (建议仅做浅层访问和字符串拼接)：</p>
     * <ul>
     *     <li>{@code #request.orderId}</li>
     *     <li>{@code #paymentId + ':' + #request.userId}</li>
     * </ul>
     *
     * <p>Available variables:</p>
     * <ul>
     *     <li>By parameter name, e.g. {@code #request}, {@code #paymentId} (requires -parameters)</li>
     *     <li>By index, e.g. {@code #p0}, {@code #p1}</li>
     * </ul>
     *
     * <p>If empty, the aspect will fall back to @IdempotencyKey / global configuration behaviour.</p>
     */
    String keyExpression() default "";
}
