package com.wzg.idempotency.exception;

/**
 * 幂等性配置异常
 * 
 * <p>当幂等性配置不正确或无法使用时抛出此异常。这通常发生在应用启动时或方法调用时。</p>
 * 
 * <h3>抛出时机：</h3>
 * <ul>
 *   <li><strong>方法返回类型为 void：</strong>
 *       <ul>
 *         <li>幂等性需要缓存执行结果，void 方法没有返回值可以缓存</li>
 *         <li>抛出位置：{@link com.wzg.idempotency.aspect.IdempotentAspect#around}</li>
 *         <li>错误消息："The annotated method doesn't return anything. Unable to perform idempotency on void return type"</li>
 *       </ul>
 *   </li>
 *   <li><strong>无法提取 payload（负载数据）：</strong>
 *       <ul>
 *         <li>方法没有参数，或者没有使用 {@link com.wzg.idempotency.annotation.IdempotencyKey} 注解标记参数</li>
 *         <li>抛出位置：{@link com.wzg.idempotency.aspect.IdempotentAspect#around}</li>
 *         <li>错误消息："Unable to get payload from the method. Ensure there is at least one parameter or that you use @IdempotencyKey"</li>
 *       </ul>
 *   </li>
 * </ul>
 * 
 * <h3>典型场景示例：</h3>
 * <pre>{@code
 * // 错误示例1：void 方法
 * @Idempotent
 * public void processOrder(Order order) {  // ❌ 抛出异常：void 方法无法使用幂等性
 *     // ...
 * }
 * 
 * // 错误示例2：无法提取 payload
 * @Idempotent
 * public String processOrder() {  // ❌ 抛出异常：没有参数，无法提取 payload
 *     return "success";
 * }
 * 
 * // 正确示例1：有返回值的方法
 * @Idempotent
 * public String processOrder(Order order) {  // ✅ 正确
 *     return "success";
 * }
 * 
 * // 正确示例2：多参数方法，使用 @IdempotencyKey 标记
 * @Idempotent
 * public String processOrder(String userId, @IdempotencyKey Order order) {  // ✅ 正确
 *     return "success";
 * }
 * }</pre>
 * 
 * <h3>如何避免此异常？</h3>
 * <ul>
 *   <li>确保被 {@link com.wzg.idempotency.annotation.Idempotent} 注解标记的方法有返回值</li>
 *   <li>确保方法至少有一个参数，或者使用 {@link com.wzg.idempotency.annotation.IdempotencyKey} 注解标记参数</li>
 *   <li>确保幂等性配置正确（如持久化存储已配置）</li>
 * </ul>
 * 
 * @see com.wzg.idempotency.annotation.Idempotent
 * @see com.wzg.idempotency.annotation.IdempotencyKey
 * @see com.wzg.idempotency.aspect.IdempotentAspect
 */
public class IdempotencyConfigurationException extends RuntimeException {
    private static final long serialVersionUID = 560587720373305487L;

    public IdempotencyConfigurationException(String message) {
        super(message);
    }
}
