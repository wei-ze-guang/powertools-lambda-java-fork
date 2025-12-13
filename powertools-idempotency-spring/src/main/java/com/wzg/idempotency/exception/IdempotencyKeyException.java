package com.wzg.idempotency.exception;

/**
 * 幂等性键异常
 * 
 * <p>当无法生成或提取幂等性键时抛出此异常。幂等性键用于唯一标识一个请求，相同的请求会生成相同的键。</p>
 * 
 * <h3>抛出时机：</h3>
 * <ul>
 *   <li><strong>无法从 payload 生成幂等性键：</strong>
 *       <ul>
 *         <li>payload 为空或 null</li>
 *         <li>无法从 payload 中提取数据来生成键</li>
 *         <li>抛出位置：{@link com.wzg.idempotency.persistence.BasePersistenceStore#getRecord}</li>
 *         <li>错误消息："No data found to create a hashed idempotency key"</li>
 *       </ul>
 *   </li>
 *   <li><strong>删除记录时无法生成键：</strong>
 *       <ul>
 *         <li>调用 {@link com.wzg.idempotency.persistence.BasePersistenceStore#deleteRecord} 时</li>
 *         <li>payload 为空或 null，无法生成键</li>
 *         <li>抛出位置：{@link com.wzg.idempotency.core.IdempotencyHandler#getFunctionResponse}</li>
 *       </ul>
 *   </li>
 * </ul>
 * 
 * <h3>处理机制：</h3>
 * <ul>
 *   <li>此异常不会被重试，因为这是配置或数据问题，不是临时错误</li>
 *   <li>会直接抛出，让调用者处理</li>
 *   <li>通常表示配置错误或数据格式不正确</li>
 * </ul>
 * 
 * <h3>幂等性键的生成方式：</h3>
 * <ul>
 *   <li><strong>使用 JMESPath：</strong>
 *       <ul>
 *         <li>如果配置了 {@link com.wzg.idempotency.config.IdempotencyConfig#eventKeyJMESPath}</li>
 *         <li>从 payload 中提取指定路径的值作为键</li>
 *         <li>例如：eventKeyJMESPath = "orderId"，则使用 payload.orderId 作为键</li>
 *       </ul>
 *   </li>
 *   <li><strong>使用哈希：</strong>
 *       <ul>
 *         <li>如果没有配置 eventKeyJMESPath，使用整个 payload 的哈希值作为键</li>
 *         <li>使用 MD5 算法计算哈希值</li>
 *         <li>如果 payload 为空，无法计算哈希值，抛出此异常</li>
 *       </ul>
 *   </li>
 * </ul>
 * 
 * <h3>典型场景示例：</h3>
 * <pre>{@code
 * // 场景1：payload 为空
 * // 方法没有参数，或者参数为 null
 * @Idempotent
 * public String processOrder() {  // ❌ 没有参数，无法提取 payload
 *     return "success";
 * }
 * 
 * // 场景2：JMESPath 路径不存在
 * // 配置了 eventKeyJMESPath = "orderId"
 * // 但 payload 中没有 orderId 字段
 * // 如果使用哈希方式，不会抛出异常；如果使用 JMESPath，可能抛出异常
 * 
 * // 场景3：payload 为 null
 * @Idempotent
 * public String processOrder(Order order) {
 *     // order 为 null，无法生成键
 *     // 抛出 IdempotencyKeyException
 * }
 * }</pre>
 * 
 * <h3>如何避免此异常？</h3>
 * <ul>
 *   <li>确保方法至少有一个参数，或者使用 {@link com.wzg.idempotency.annotation.IdempotencyKey} 注解标记参数</li>
 *   <li>确保 payload 不为 null 或空</li>
 *   <li>如果使用 JMESPath，确保路径存在且有效</li>
 *   <li>确保 payload 可以被序列化为 JSON</li>
 * </ul>
 * 
 * <h3>注意事项：</h3>
 * <ul>
 *   <li>此异常表示配置或数据问题，不是临时错误，不应该重试</li>
 *   <li>应该检查配置和数据结构，确保正确</li>
 *   <li>如果使用 JMESPath，确保路径正确且 payload 中包含该路径</li>
 * </ul>
 * 
 * @see com.wzg.idempotency.config.IdempotencyConfig
 * @see com.wzg.idempotency.persistence.BasePersistenceStore
 * @see com.wzg.idempotency.annotation.IdempotencyKey
 */
public class IdempotencyKeyException extends RuntimeException {
    private static final long serialVersionUID = -8514965705001281773L;

    public IdempotencyKeyException(String message) {
        super(message);
    }
}
