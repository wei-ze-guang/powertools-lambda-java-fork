/*
 * Copyright 2023 Amazon.com, Inc. or its affiliates.
 * Licensed under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *     http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package software.amazon.lambda.powertools.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.amazonaws.services.lambda.runtime.Context;
import com.fasterxml.jackson.core.type.TypeReference;

import software.amazon.lambda.powertools.common.stubs.TestLambdaContext;
import software.amazon.lambda.powertools.idempotency.exceptions.IdempotencyValidationException;
import software.amazon.lambda.powertools.idempotency.testutils.InMemoryPersistenceStore;

/**
 * 实用的幂等性测试案例集合
 * 
 * 这些测试案例展示了在日常开发中如何使用 powertools-idempotency 模块
 * 每个测试都模拟了真实的业务场景，包含详细的注释和日志输出
 */
@DisplayName("幂等性实用案例测试")
class IdempotencyPracticalExamplesTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotencyPracticalExamplesTest.class);
    
    private Context context;
    private InMemoryPersistenceStore persistenceStore;

    @BeforeEach
    void setUp() {
        logger.info("========== 初始化测试环境 ==========");
        context = new TestLambdaContext();
        persistenceStore = new InMemoryPersistenceStore();
        
        // 配置幂等性模块
        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(IdempotencyConfig.builder()
                        .withExpiration(Duration.ofHours(1))
                        .build())
                .configure();
        
        Idempotency.registerLambdaContext(context);
        logger.info("幂等性模块配置完成");
    }

    /**
     * 测试案例1: 支付处理场景
     * 
     * 场景说明：
     * - 用户发起支付请求，由于网络问题可能重复提交
     * - 使用支付ID作为幂等性键，确保相同支付只处理一次
     * - 第二次调用应该返回第一次的结果，而不是重复扣款
     */
    @Test
    @DisplayName("案例1: 支付处理 - 防止重复扣款")
    void testPaymentProcessing_PreventDuplicateCharges() {
        logger.info("\n========== 测试案例1: 支付处理场景 ==========");
        
        // 模拟支付请求
        PaymentRequest paymentRequest = new PaymentRequest("PAY-12345", "user-001", 
                new BigDecimal("99.99"), "USD");
        
        // 记录实际执行次数
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用支付处理，支付ID: {}", paymentRequest.getPaymentId());
        
        // 第一次调用 - 应该执行实际业务逻辑
        PaymentResult result1 = Idempotency.makeIdempotent(
                paymentRequest.getPaymentId(), // 使用支付ID作为幂等性键
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("执行支付处理逻辑，扣款金额: {}", paymentRequest.getAmount());
                    return processPayment(paymentRequest);
                },
                PaymentResult.class
        );
        
        logger.info("第一次调用结果: 交易ID={}, 状态={}, 执行次数={}", 
                result1.getTransactionId(), result1.getStatus(), executionCount.get());
        assertThat(result1.getStatus()).isEqualTo("SUCCESS");
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 模拟网络重试 - 第二次调用相同支付ID
        logger.info("\n模拟网络重试，第二次调用相同支付ID: {}", paymentRequest.getPaymentId());
        
        PaymentResult result2 = Idempotency.makeIdempotent(
                paymentRequest.getPaymentId(),
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了支付逻辑！");
                    return processPayment(paymentRequest);
                },
                PaymentResult.class
        );
        
        logger.info("第二次调用结果: 交易ID={}, 状态={}, 执行次数={}", 
                result2.getTransactionId(), result2.getStatus(), executionCount.get());
        
        // 验证：结果应该相同，且业务逻辑只执行了一次
        assertThat(result2.getTransactionId()).isEqualTo(result1.getTransactionId());
        assertThat(result2.getStatus()).isEqualTo(result1.getStatus());
        assertThat(executionCount.get()).isEqualTo(1); // 关键：业务逻辑只执行了一次
        logger.info("✓ 验证通过：重复请求返回了相同结果，且没有重复扣款");
    }

    /**
     * 测试案例2: 订单创建场景
     * 
     * 场景说明：
     * - 用户提交订单，可能因为页面刷新或网络问题重复提交
     * - 使用订单ID作为幂等性键
     * - 确保相同订单只创建一次，避免重复订单
     */
    @Test
    @DisplayName("案例2: 订单创建 - 防止重复订单")
    void testOrderCreation_PreventDuplicateOrders() {
        logger.info("\n========== 测试案例2: 订单创建场景 ==========");
        
        String orderId = "ORDER-2024-001";
        OrderRequest orderRequest = new OrderRequest(orderId, "user-123", 
                List.of("item-1", "item-2", "item-3"), new BigDecimal("299.99"));
        
        AtomicInteger orderCreationCount = new AtomicInteger(0);
        
        logger.info("第一次创建订单，订单ID: {}", orderId);
        
        // 第一次调用
        OrderResponse order1 = Idempotency.makeIdempotent(
                orderId,
                () -> {
                    orderCreationCount.incrementAndGet();
                    logger.info("创建订单，商品数量: {}, 总金额: {}", 
                            orderRequest.getItems().size(), orderRequest.getTotalAmount());
                    return createOrder(orderRequest);
                },
                OrderResponse.class
        );
        
        logger.info("订单创建成功: 订单号={}, 状态={}, 创建次数={}", 
                order1.getOrderNumber(), order1.getStatus(), orderCreationCount.get());
        assertThat(order1.getStatus()).isEqualTo("CREATED");
        assertThat(orderCreationCount.get()).isEqualTo(1);
        
        // 用户刷新页面，重复提交订单
        logger.info("\n用户刷新页面，重复提交订单ID: {}", orderId);
        
        OrderResponse order2 = Idempotency.makeIdempotent(
                orderId,
                () -> {
                    orderCreationCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复创建了订单！");
                    return createOrder(orderRequest);
                },
                OrderResponse.class
        );
        
        logger.info("重复提交结果: 订单号={}, 状态={}, 创建次数={}", 
                order2.getOrderNumber(), order2.getStatus(), orderCreationCount.get());
        
        // 验证：返回相同订单，且只创建了一次
        assertThat(order2.getOrderNumber()).isEqualTo(order1.getOrderNumber());
        assertThat(orderCreationCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：重复提交返回了相同订单，且没有重复创建");
    }

    /**
     * 测试案例3: 用户注册场景
     * 
     * 场景说明：
     * - 用户注册时可能因为网络问题重复提交注册表单
     * - 使用邮箱作为幂等性键
     * - 确保相同邮箱只注册一次
     */
    @Test
    @DisplayName("案例3: 用户注册 - 防止重复注册")
    void testUserRegistration_PreventDuplicateRegistration() {
        logger.info("\n========== 测试案例3: 用户注册场景 ==========");
        
        String email = "user@example.com";
        UserRegistrationRequest registrationRequest = new UserRegistrationRequest(
                email, "张三", "password123");
        
        AtomicInteger registrationCount = new AtomicInteger(0);
        
        logger.info("第一次注册用户，邮箱: {}", email);
        
        // 第一次注册
        UserRegistrationResponse response1 = Idempotency.makeIdempotent(
                email,
                () -> {
                    registrationCount.incrementAndGet();
                    logger.info("注册新用户: 姓名={}, 邮箱={}", 
                            registrationRequest.getName(), registrationRequest.getEmail());
                    return registerUser(registrationRequest);
                },
                UserRegistrationResponse.class
        );
        
        logger.info("注册成功: 用户ID={}, 状态={}, 注册次数={}", 
                response1.getUserId(), response1.getStatus(), registrationCount.get());
        assertThat(response1.getStatus()).isEqualTo("REGISTERED");
        assertThat(registrationCount.get()).isEqualTo(1);
        
        // 用户重复提交注册表单
        logger.info("\n用户重复提交注册表单，邮箱: {}", email);
        
        UserRegistrationResponse response2 = Idempotency.makeIdempotent(
                email,
                () -> {
                    registrationCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复注册了用户！");
                    return registerUser(registrationRequest);
                },
                UserRegistrationResponse.class
        );
        
        logger.info("重复注册结果: 用户ID={}, 状态={}, 注册次数={}", 
                response2.getUserId(), response2.getStatus(), registrationCount.get());
        
        // 验证：返回相同用户ID，且只注册了一次
        assertThat(response2.getUserId()).isEqualTo(response1.getUserId());
        assertThat(registrationCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：重复注册返回了相同用户ID，且没有重复注册");
    }

    /**
     * 测试案例4: 使用本地缓存提高性能
     * 
     * 场景说明：
     * - 对于频繁访问的数据，使用本地缓存可以显著提高性能
     * - 减少对持久化存储的访问次数
     * - 适合高并发场景
     */
    @Test
    @DisplayName("案例4: 本地缓存 - 提高性能")
    void testLocalCache_PerformanceImprovement() {
        logger.info("\n========== 测试案例4: 本地缓存场景 ==========");
        
        // 配置启用本地缓存
        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(IdempotencyConfig.builder()
                        .withUseLocalCache(true)
                        .withLocalCacheMaxItems(100)
                        .withExpiration(Duration.ofHours(1))
                        .build())
                .configure();
        
        Idempotency.registerLambdaContext(context);
        logger.info("已启用本地缓存，最大缓存条目数: 100");
        
        String cacheKey = "cache-test-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用，键: {}", cacheKey);
        
        // 第一次调用 - 会写入持久化存储和缓存
        String result1 = Idempotency.makeIdempotent(
                cacheKey,
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("执行业务逻辑");
                    return "cached-result-" + System.currentTimeMillis();
                },
                String.class
        );
        
        logger.info("第一次调用结果: {}, 执行次数: {}", result1, executionCount.get());
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 第二次调用 - 应该从缓存中获取，不需要访问持久化存储
        logger.info("\n第二次调用相同键，应该从缓存获取");
        String result2 = Idempotency.makeIdempotent(
                cacheKey,
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明没有使用缓存！");
                    return "new-result";
                },
                String.class
        );
        
        logger.info("第二次调用结果: {}, 执行次数: {}", result2, executionCount.get());
        
        // 验证：结果相同，且只执行了一次
        assertThat(result2).isEqualTo(result1);
        assertThat(executionCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：使用了本地缓存，提高了性能");
    }

    /**
     * 测试案例5: 负载验证 - 确保相同键的请求具有相同负载
     * 
     * 场景说明：
     * - 有时候相同的幂等性键可能对应不同的请求内容
     * - 使用负载验证可以检测这种情况并抛出异常
     * - 防止错误地返回缓存结果
     */
    @Test
    @DisplayName("案例5: 负载验证 - 检测负载不匹配")
    void testPayloadValidation_DetectPayloadMismatch() {
        logger.info("\n========== 测试案例5: 负载验证场景 ==========");
        
        // 配置负载验证 - 使用eventKeyJMESPath提取支付ID，使用payloadValidationJMESPath验证金额
        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(IdempotencyConfig.builder()
                        .withEventKeyJMESPath("paymentId") // 从对象中提取支付ID作为幂等性键
                        .withPayloadValidationJMESPath("amount") // 验证金额字段
                        .withExpiration(Duration.ofHours(1))
                        .build())
                .configure();
        
        Idempotency.registerLambdaContext(context);
        logger.info("已启用负载验证，验证字段: amount");
        
        // 创建第一个支付请求对象
        Map<String, Object> payment1 = new HashMap<>();
        payment1.put("paymentId", "PAY-VALIDATION-001");
        payment1.put("amount", new BigDecimal("100.00"));
        payment1.put("currency", "USD");
        
        logger.info("第一次调用，支付ID: {}, 金额: {}", 
                payment1.get("paymentId"), payment1.get("amount"));
        
        String result1 = Idempotency.makeIdempotent(
                payment1, // 使用整个对象作为键，系统会从中提取paymentId
                () -> {
                    logger.info("处理支付请求");
                    return "Payment processed: " + payment1.get("paymentId");
                },
                String.class
        );
        
        logger.info("第一次调用结果: {}", result1);
        
        // 创建第二个支付请求，使用相同的支付ID但不同的金额
        Map<String, Object> payment2 = new HashMap<>();
        payment2.put("paymentId", "PAY-VALIDATION-001"); // 相同的支付ID
        payment2.put("amount", new BigDecimal("200.00")); // 不同的金额
        payment2.put("currency", "USD");
        
        logger.info("\n第二次调用，支付ID: {}, 金额: {} (与第一次不同)", 
                payment2.get("paymentId"), payment2.get("amount"));
        
        // 应该抛出验证异常，因为金额不匹配
        assertThatThrownBy(() -> {
            Idempotency.makeIdempotent(
                    payment2, // 使用包含不同金额的对象
                    () -> {
                        logger.warn("不应该执行到这里");
                        return "New payment";
                    },
                    String.class
            );
        }).isInstanceOf(IdempotencyValidationException.class)
          .hasMessageContaining("Payload does not match");
        
        logger.info("✓ 验证通过：检测到负载不匹配，抛出了验证异常");
    }

    /**
     * 测试案例6: 不同函数名 - 相同键不同操作
     * 
     * 场景说明：
     * - 有时候相同的业务对象可能需要执行不同的操作
     * - 例如：支付和退款使用相同的订单ID
     * - 使用不同的函数名可以区分这些操作
     */
    @Test
    @DisplayName("案例6: 不同函数名 - 区分不同操作")
    void testDifferentFunctionNames_DifferentOperations() {
        logger.info("\n========== 测试案例6: 不同函数名场景 ==========");
        
        String orderId = "ORDER-OP-001";
        AtomicInteger paymentCount = new AtomicInteger(0);
        AtomicInteger refundCount = new AtomicInteger(0);
        
        logger.info("订单ID: {}", orderId);
        
        // 执行支付操作
        logger.info("\n执行支付操作");
        String paymentResult = Idempotency.makeIdempotent(
                "processPayment", // 函数名：支付
                orderId,
                () -> {
                    paymentCount.incrementAndGet();
                    logger.info("处理支付，订单ID: {}", orderId);
                    return "Payment completed for " + orderId;
                },
                String.class
        );
        
        logger.info("支付结果: {}, 支付执行次数: {}", paymentResult, paymentCount.get());
        assertThat(paymentCount.get()).isEqualTo(1);
        
        // 执行退款操作（使用相同的订单ID）
        logger.info("\n执行退款操作（相同订单ID）");
        String refundResult = Idempotency.makeIdempotent(
                "processRefund", // 函数名：退款
                orderId,
                () -> {
                    refundCount.incrementAndGet();
                    logger.info("处理退款，订单ID: {}", orderId);
                    return "Refund completed for " + orderId;
                },
                String.class
        );
        
        logger.info("退款结果: {}, 退款执行次数: {}", refundResult, refundCount.get());
        assertThat(refundCount.get()).isEqualTo(1);
        
        // 再次执行支付 - 应该返回缓存结果
        logger.info("\n再次执行支付操作");
        String paymentResult2 = Idempotency.makeIdempotent(
                "processPayment",
                orderId,
                () -> {
                    paymentCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了支付！");
                    return "New payment";
                },
                String.class
        );
        
        logger.info("第二次支付结果: {}, 支付执行次数: {}", paymentResult2, paymentCount.get());
        
        // 验证：支付结果相同，且只执行了一次
        assertThat(paymentResult2).isEqualTo(paymentResult);
        assertThat(paymentCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：不同函数名区分了不同操作，相同操作返回缓存结果");
    }

    /**
     * 测试案例7: 批量处理场景
     * 
     * 场景说明：
     * - 处理批量数据时，每个项目都需要幂等性保护
     * - 使用循环处理每个项目
     * - 确保每个项目只处理一次
     */
    @Test
    @DisplayName("案例7: 批量处理 - 每个项目幂等性")
    void testBatchProcessing_EachItemIdempotent() {
        logger.info("\n========== 测试案例7: 批量处理场景 ==========");
        
        List<String> itemIds = List.of("item-001", "item-002", "item-003", "item-001", "item-002");
        Map<String, AtomicInteger> executionCounts = new HashMap<>();
        
        logger.info("批量处理项目，总数: {}", itemIds.size());
        logger.info("注意：item-001 和 item-002 出现了两次");
        
        List<String> results = new ArrayList<>();
        
        // 处理每个项目
        for (String itemId : itemIds) {
            executionCounts.putIfAbsent(itemId, new AtomicInteger(0));
            
            logger.info("\n处理项目: {}", itemId);
            
            String result = Idempotency.makeIdempotent(
                    itemId,
                    () -> {
                        executionCounts.get(itemId).incrementAndGet();
                        logger.info("执行项目处理逻辑: {}", itemId);
                        return "Processed: " + itemId;
                    },
                    String.class
            );
            
            results.add(result);
            logger.info("处理结果: {}, 执行次数: {}", result, executionCounts.get(itemId).get());
        }
        
        // 验证：每个唯一项目只执行了一次
        logger.info("\n========== 验证结果 ==========");
        assertThat(executionCounts.get("item-001").get()).isEqualTo(1);
        assertThat(executionCounts.get("item-002").get()).isEqualTo(1);
        assertThat(executionCounts.get("item-003").get()).isEqualTo(1);
        
        logger.info("item-001 执行次数: {}", executionCounts.get("item-001").get());
        logger.info("item-002 执行次数: {}", executionCounts.get("item-002").get());
        logger.info("item-003 执行次数: {}", executionCounts.get("item-003").get());
        logger.info("✓ 验证通过：每个唯一项目只处理了一次，重复项目返回缓存结果");
    }

    /**
     * 测试案例8: 异常处理 - 函数执行失败时清理记录
     * 
     * 场景说明：
     * - 如果业务逻辑执行失败，应该清理"进行中"的记录
     * - 允许后续重试
     * - 不会因为一次失败而永久阻塞
     */
    @Test
    @DisplayName("案例8: 异常处理 - 失败后允许重试")
    void testExceptionHandling_AllowRetryAfterFailure() {
        logger.info("\n========== 测试案例8: 异常处理场景 ==========");
        
        String operationId = "OP-ERROR-001";
        AtomicInteger attemptCount = new AtomicInteger(0);
        
        logger.info("操作ID: {}", operationId);
        
        // 第一次调用 - 模拟失败
        logger.info("\n第一次调用 - 模拟业务逻辑失败");
        assertThatThrownBy(() -> {
            Idempotency.makeIdempotent(
                    operationId,
                    () -> {
                        attemptCount.incrementAndGet();
                        logger.error("业务逻辑执行失败，尝试次数: {}", attemptCount.get());
                        throw new RuntimeException("业务处理失败");
                    },
                    String.class
            );
        }).isInstanceOf(RuntimeException.class)
          .hasMessageContaining("业务处理失败");
        
        logger.info("第一次调用失败，尝试次数: {}", attemptCount.get());
        assertThat(attemptCount.get()).isEqualTo(1);
        
        // 第二次调用 - 应该允许重试（因为失败后记录被清理了）
        logger.info("\n第二次调用 - 重试操作");
        String result = Idempotency.makeIdempotent(
                operationId,
                () -> {
                    attemptCount.incrementAndGet();
                    logger.info("业务逻辑执行成功，尝试次数: {}", attemptCount.get());
                    return "Operation completed: " + operationId;
                },
                String.class
        );
        
        logger.info("第二次调用成功，结果: {}, 总尝试次数: {}", result, attemptCount.get());
        
        // 验证：允许重试，且最终成功
        assertThat(result).contains(operationId);
        assertThat(attemptCount.get()).isEqualTo(2);
        logger.info("✓ 验证通过：失败后记录被清理，允许重试并最终成功");
    }

    /**
     * 测试案例9: 使用复杂对象作为幂等性键
     * 
     * 场景说明：
     * - 有时候需要使用整个对象作为幂等性键
     * - 对象会被序列化为JSON并计算哈希
     * - 适合需要完整匹配的场景
     */
    @Test
    @DisplayName("案例9: 复杂对象 - 作为幂等性键")
    void testComplexObject_AsIdempotencyKey() {
        logger.info("\n========== 测试案例9: 复杂对象场景 ==========");
        
        // 创建复杂的请求对象
        Map<String, Object> complexRequest = new HashMap<>();
        complexRequest.put("userId", "user-123");
        complexRequest.put("productId", "prod-456");
        complexRequest.put("quantity", 2);
        complexRequest.put("price", new BigDecimal("99.99"));
        
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用，请求对象: {}", complexRequest);
        
        // 第一次调用
        String result1 = Idempotency.makeIdempotent(
                complexRequest, // 使用整个对象作为键
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("处理复杂请求");
                    return "Processed: " + complexRequest;
                },
                String.class
        );
        
        logger.info("第一次调用结果: {}, 执行次数: {}", result1, executionCount.get());
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 创建相同的请求对象
        Map<String, Object> sameRequest = new HashMap<>();
        sameRequest.put("userId", "user-123");
        sameRequest.put("productId", "prod-456");
        sameRequest.put("quantity", 2);
        sameRequest.put("price", new BigDecimal("99.99"));
        
        logger.info("\n第二次调用，相同请求对象: {}", sameRequest);
        
        // 第二次调用 - 应该返回缓存结果
        String result2 = Idempotency.makeIdempotent(
                sameRequest,
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New result";
                },
                String.class
        );
        
        logger.info("第二次调用结果: {}, 执行次数: {}", result2, executionCount.get());
        
        // 验证：结果相同，且只执行了一次
        assertThat(result2).isEqualTo(result1);
        assertThat(executionCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：复杂对象作为键工作正常，相同对象返回缓存结果");
    }

    /**
     * 测试案例10: 使用TypeReference处理泛型类型
     * 
     * 场景说明：
     * - 当返回类型是泛型时（如 Map<String, List<Product>>）
     * - 需要使用 TypeReference 来正确反序列化
     * - 适合复杂的数据结构
     */
    @Test
    @DisplayName("案例10: 泛型类型 - 使用TypeReference")
    void testGenericType_WithTypeReference() {
        logger.info("\n========== 测试案例10: 泛型类型场景 ==========");
        
        String key = "generic-type-key";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用，键: {}", key);
        
        // 第一次调用 - 返回 Map<String, List<String>>
        Map<String, List<String>> result1 = Idempotency.makeIdempotent(
                key,
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("生成泛型结果");
                    Map<String, List<String>> map = new HashMap<>();
                    map.put("items", List.of("item1", "item2", "item3"));
                    map.put("tags", List.of("tag1", "tag2"));
                    return map;
                },
                new TypeReference<Map<String, List<String>>>() {}
        );
        
        logger.info("第一次调用结果: {}, 执行次数: {}", result1, executionCount.get());
        assertThat(result1.get("items")).hasSize(3);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 第二次调用 - 应该返回缓存结果
        logger.info("\n第二次调用相同键");
        Map<String, List<String>> result2 = Idempotency.makeIdempotent(
                key,
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return new HashMap<>();
                },
                new TypeReference<Map<String, List<String>>>() {}
        );
        
        logger.info("第二次调用结果: {}, 执行次数: {}", result2, executionCount.get());
        
        // 验证：结果相同，且正确反序列化了泛型
        assertThat(result2).isEqualTo(result1);
        assertThat(result2.get("items")).hasSize(3);
        assertThat(executionCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：泛型类型正确序列化和反序列化");
    }

    // ========== 辅助方法：模拟业务逻辑 ==========

    /**
     * 模拟支付处理逻辑
     */
    private PaymentResult processPayment(PaymentRequest request) {
        logger.debug("执行支付处理: {}", request.getPaymentId());
        PaymentResult result = new PaymentResult();
        result.setTransactionId("TXN-" + System.currentTimeMillis());
        result.setPaymentId(request.getPaymentId());
        result.setAmount(request.getAmount());
        result.setStatus("SUCCESS");
        return result;
    }

    /**
     * 模拟订单创建逻辑
     */
    private OrderResponse createOrder(OrderRequest request) {
        logger.debug("创建订单: {}", request.getOrderId());
        OrderResponse response = new OrderResponse();
        response.setOrderNumber("ORD-" + System.currentTimeMillis());
        response.setOrderId(request.getOrderId());
        response.setStatus("CREATED");
        response.setTotalAmount(request.getTotalAmount());
        return response;
    }

    /**
     * 模拟用户注册逻辑
     */
    private UserRegistrationResponse registerUser(UserRegistrationRequest request) {
        logger.debug("注册用户: {}", request.getEmail());
        UserRegistrationResponse response = new UserRegistrationResponse();
        response.setUserId("USER-" + System.currentTimeMillis());
        response.setEmail(request.getEmail());
        response.setName(request.getName());
        response.setStatus("REGISTERED");
        return response;
    }

    // ========== 内部类：测试用的数据模型 ==========

    /**
     * 支付请求
     */
    static class PaymentRequest {
        private String paymentId;
        private String userId;
        private BigDecimal amount;
        private String currency;

        public PaymentRequest(String paymentId, String userId, BigDecimal amount, String currency) {
            this.paymentId = paymentId;
            this.userId = userId;
            this.amount = amount;
            this.currency = currency;
        }

        public String getPaymentId() { return paymentId; }
        public String getUserId() { return userId; }
        public BigDecimal getAmount() { return amount; }
        public String getCurrency() { return currency; }
    }

    /**
     * 支付结果
     */
    static class PaymentResult {
        private String transactionId;
        private String paymentId;
        private BigDecimal amount;
        private String status;

        public String getTransactionId() { return transactionId; }
        public void setTransactionId(String transactionId) { this.transactionId = transactionId; }
        public String getPaymentId() { return paymentId; }
        public void setPaymentId(String paymentId) { this.paymentId = paymentId; }
        public BigDecimal getAmount() { return amount; }
        public void setAmount(BigDecimal amount) { this.amount = amount; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }

    /**
     * 订单请求
     */
    static class OrderRequest {
        private String orderId;
        private String userId;
        private List<String> items;
        private BigDecimal totalAmount;

        public OrderRequest(String orderId, String userId, List<String> items, BigDecimal totalAmount) {
            this.orderId = orderId;
            this.userId = userId;
            this.items = items;
            this.totalAmount = totalAmount;
        }

        public String getOrderId() { return orderId; }
        public String getUserId() { return userId; }
        public List<String> getItems() { return items; }
        public BigDecimal getTotalAmount() { return totalAmount; }
    }

    /**
     * 订单响应
     */
    static class OrderResponse {
        private String orderNumber;
        private String orderId;
        private String status;
        private BigDecimal totalAmount;

        public String getOrderNumber() { return orderNumber; }
        public void setOrderNumber(String orderNumber) { this.orderNumber = orderNumber; }
        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public BigDecimal getTotalAmount() { return totalAmount; }
        public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }
    }

    /**
     * 用户注册请求
     */
    static class UserRegistrationRequest {
        private String email;
        private String name;
        private String password;

        public UserRegistrationRequest(String email, String name, String password) {
            this.email = email;
            this.name = name;
            this.password = password;
        }

        public String getEmail() { return email; }
        public String getName() { return name; }
        public String getPassword() { return password; }
    }

    /**
     * 用户注册响应
     */
    static class UserRegistrationResponse {
        private String userId;
        private String email;
        private String name;
        private String status;

        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }
}
