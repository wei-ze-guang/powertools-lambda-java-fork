package com.wzg.idempotency.exception;

/**
 * 幂等性验证异常
 * 
 * <p>当载荷（payload）验证失败时抛出此异常。这通常发生在使用相同的幂等性键但载荷内容不同的情况下。</p>
 * 
 * <h3>抛出时机：</h3>
 * <ul>
 *   <li><strong>载荷验证失败：</strong>
 *       <ul>
 *         <li>调用 {@link com.wzg.idempotency.persistence.BasePersistenceStore#getRecord} 时</li>
 *         <li>如果启用了载荷验证（{@link com.wzg.idempotency.config.IdempotencyConfig#payloadValidationEnabled}）</li>
 *         <li>当前请求的载荷与已存储记录的载荷不一致</li>
 *         <li>抛出位置：{@link com.wzg.idempotency.persistence.BasePersistenceStore#validatePayload}</li>
 *         <li>错误消息："Payload does not match stored record for this event key"</li>
 *       </ul>
 *   </li>
 * </ul>
 * 
 * <h3>载荷验证机制：</h3>
 * <ul>
 *   <li><strong>验证方式：</strong>
 *       <ul>
 *         <li>使用配置的 {@link com.wzg.idempotency.config.IdempotencyConfig#payloadValidationJMESPath} 提取载荷的特定部分</li>
 *         <li>计算提取部分的哈希值（MD5）</li>
 *         <li>与已存储记录的载荷哈希值进行比较</li>
 *         <li>如果不一致，抛出此异常</li>
 *       </ul>
 *   </li>
 *   <li><strong>验证目的：</strong>
 *       <ul>
 *         <li>防止恶意请求：相同键但不同内容的请求不应该被误判为重复</li>
 *         <li>保证数据一致性：确保相同键的请求具有相同的内容</li>
 *         <li>提高安全性：防止攻击者使用相同的键但不同的载荷来绕过幂等性检查</li>
 *       </ul>
 *   </li>
 * </ul>
 * 
 * <h3>处理机制：</h3>
 * <ul>
 *   <li>此异常不会被重试，因为这是数据不一致问题，不是临时错误</li>
 *   <li>会直接抛出，让调用者处理</li>
 *   <li>通常表示请求数据被篡改或配置错误</li>
 * </ul>
 * 
 * <h3>典型场景示例：</h3>
 * <pre>{@code
 * // 场景1：相同键但不同载荷
 * // 第一次请求：orderId = "123", amount = 100.0
 * // 第二次请求：orderId = "123", amount = 200.0  // 相同键但金额不同
 * // 如果启用了载荷验证，会抛出此异常
 * 
 * // 场景2：恶意请求
 * // 攻击者使用相同的 orderId 但不同的订单内容
 * // 如果启用了载荷验证，会抛出此异常，防止攻击
 * 
 * // 场景3：配置错误
 * // payloadValidationJMESPath 配置不正确，导致提取的载荷部分不一致
 * // 会抛出此异常
 * }</pre>
 * 
 * <h3>为什么需要载荷验证？</h3>
 * <ul>
 *   <li><strong>防止恶意请求：</strong>防止攻击者使用相同的键但不同的载荷来绕过幂等性检查</li>
 *   <li><strong>保证数据一致性：</strong>确保相同键的请求具有相同的内容</li>
 *   <li><strong>提高安全性：</strong>防止数据被篡改</li>
 *   <li><strong>业务逻辑保护：</strong>防止业务逻辑错误导致的数据不一致</li>
 * </ul>
 * 
 * <h3>如何配置载荷验证？</h3>
 * <ul>
 *   <li>启用载荷验证：设置 {@link com.wzg.idempotency.config.IdempotencyConfig#payloadValidationEnabled} = true</li>
 *   <li>配置验证路径：设置 {@link com.wzg.idempotency.config.IdempotencyConfig#payloadValidationJMESPath}</li>
 *   <li>例如：payloadValidationJMESPath = "orderId"（只验证 orderId 字段）</li>
 *   <li>例如：payloadValidationJMESPath = "*"（验证整个 payload）</li>
 * </ul>
 * 
 * <h3>如何避免此异常？</h3>
 * <ul>
 *   <li>确保相同键的请求具有相同的载荷内容</li>
 *   <li>如果载荷确实需要不同，使用不同的幂等性键</li>
 *   <li>检查 payloadValidationJMESPath 配置是否正确</li>
 *   <li>确保载荷可以被正确序列化和反序列化</li>
 * </ul>
 * 
 * <h3>注意事项：</h3>
 * <ul>
 *   <li>此异常表示数据不一致问题，不是临时错误，不应该重试</li>
 *   <li>应该检查请求数据和配置</li>
 *   <li>如果频繁出现，可能需要检查业务逻辑或配置</li>
 *   <li>如果不需要载荷验证，可以禁用（payloadValidationEnabled = false）</li>
 * </ul>
 * 
 * @see com.wzg.idempotency.config.IdempotencyConfig
 * @see com.wzg.idempotency.persistence.BasePersistenceStore
 */
public class IdempotencyValidationException extends RuntimeException {
    private static final long serialVersionUID = -4218652810664634761L;

    public IdempotencyValidationException() {
        super();
    }

    public IdempotencyValidationException(String message) {
        super(message);
    }
}
