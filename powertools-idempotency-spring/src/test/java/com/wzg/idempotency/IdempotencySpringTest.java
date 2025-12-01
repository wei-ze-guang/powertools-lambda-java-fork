package com.wzg.idempotency;

import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.JsonConfig;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spring Boot Idempotency 模块测试用例
 * 
 * 这些测试展示了如何在Spring Boot环境中使用幂等性功能
 */
@DisplayName("Spring Boot 幂等性测试")
class IdempotencySpringTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotencySpringTest.class);
    
    private ExecutionContext executionContext;
    private InMemoryPersistenceStore persistenceStore;
    private IdempotencyConfig config;

    @BeforeEach
    void setUp() {
        logger.info("========== 初始化测试环境 ==========");
        
        // 创建执行上下文
        executionContext = new ExecutionContext() {
            @Override
            public OptionalInt getRemainingTimeInMillis() {
                return OptionalInt.empty(); // Spring Boot中可以不设置超时
            }
            
            @Override
            public String getFunctionName() {
                return "test-service";
            }
        };
        
        // 创建内存存储
        persistenceStore = new InMemoryPersistenceStore();
        
        // 创建配置
        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(true)
                .withLocalCacheMaxItems(100)
                .build();
        
        config.setExecutionContext(executionContext);
        
        // 配置Idempotency
        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(config)
                .configure();
        
        Idempotency.registerExecutionContext(executionContext);
        
        logger.info("幂等性模块配置完成");
    }

    /**
     * 测试案例1: 基本幂等性功能
     * 
     * 场景：支付处理，防止重复扣款
     */
    @Test
    @DisplayName("测试1: 基本幂等性 - 防止重复执行")
    void testBasicIdempotency_PreventDuplicateExecution() {
        logger.info("\n========== 测试1: 基本幂等性功能 ==========");
        
        String paymentId = "PAY-001";
        AtomicInteger executionCount = new AtomicInteger(0);
        
        logger.info("第一次调用，支付ID: {}", paymentId);
        
        // 第一次调用 - 应该执行
        String result1 = Idempotency.makeIdempotent(
                paymentId,
                () -> {
                    executionCount.incrementAndGet();
                    logger.info("执行业务逻辑，执行次数: {}", executionCount.get());
                    return "Payment processed: " + paymentId;
                },
                String.class
        );
        
        logger.info("第一次调用结果: {}, 执行次数: {}", result1, executionCount.get());
        assertThat(result1).contains(paymentId);
        assertThat(executionCount.get()).isEqualTo(1);
        
        // 第二次调用 - 应该返回缓存结果
        logger.info("\n第二次调用相同支付ID: {}", paymentId);
        String result2 = Idempotency.makeIdempotent(
                paymentId,
                () -> {
                    executionCount.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return "New payment";
                },
                String.class
        );
        
        logger.info("第二次调用结果: {}, 执行次数: {}", result2, executionCount.get());
        
        // 验证：结果相同，且只执行了一次
        assertThat(result2).isEqualTo(result1);
        assertThat(executionCount.get()).isEqualTo(1);
        logger.info("✓ 验证通过：重复请求返回了相同结果，且没有重复执行");
    }

    /**
     * 测试案例2: 使用函数式API
     */
    @Test
    @DisplayName("测试2: 函数式API - 单参数方法")
    void testFunctionalAPI_SingleParameter() {
        logger.info("\n========== 测试2: 函数式API ==========");
        
        PaymentRequest request = new PaymentRequest("PAY-002", 100.0);
        AtomicInteger count = new AtomicInteger(0);
        
        logger.info("调用支付处理，订单ID: {}", request.getOrderId());
        
        // 使用lambda包装以跟踪执行次数
        PaymentResponse response = Idempotency.makeIdempotent(
                (PaymentRequest req) -> {
                    count.incrementAndGet();
                    return processPayment(req);
                },
                request,
                PaymentResponse.class
        );
        
        logger.info("支付结果: {}, 执行次数: {}", response.getStatus(), count.get());
        assertThat(response.getStatus()).isEqualTo("SUCCESS");
        assertThat(count.get()).isEqualTo(1);
        
        // 再次调用相同请求
        logger.info("\n再次调用相同请求");
        PaymentResponse response2 = Idempotency.makeIdempotent(
                (PaymentRequest req) -> {
                    count.incrementAndGet();
                    logger.warn("警告：如果看到这条日志，说明重复执行了！");
                    return processPayment(req);
                },
                request,
                PaymentResponse.class
        );
        
        logger.info("第二次结果: {}, 执行次数: {}", response2.getStatus(), count.get());
        assertThat(response2.getTransactionId()).isEqualTo(response.getTransactionId());
        assertThat(count.get()).isEqualTo(1);
        logger.info("✓ 验证通过：函数式API工作正常");
    }

    /**
     * 测试案例3: 使用泛型类型
     */
    @Test
    @DisplayName("测试3: 泛型类型支持")
    void testGenericType_WithTypeReference() {
        logger.info("\n========== 测试3: 泛型类型支持 ==========");
        
        String key = "generic-key";
        AtomicInteger count = new AtomicInteger(0);
        
        logger.info("第一次调用，键: {}", key);
        
        Map<String, String> result1 = Idempotency.makeIdempotent(
                key,
                () -> {
                    count.incrementAndGet();
                    logger.info("生成泛型结果");
                    Map<String, String> map = new HashMap<>();
                    map.put("status", "success");
                    map.put("message", "processed");
                    return map;
                },
                new TypeReference<Map<String, String>>() {}
        );
        
        logger.info("第一次结果: {}, 执行次数: {}", result1, count.get());
        assertThat(result1.get("status")).isEqualTo("success");
        assertThat(count.get()).isEqualTo(1);
        
        // 第二次调用
        logger.info("\n第二次调用相同键");
        Map<String, String> result2 = Idempotency.makeIdempotent(
                key,
                () -> {
                    count.incrementAndGet();
                    return new HashMap<>();
                },
                new TypeReference<Map<String, String>>() {}
        );
        
        logger.info("第二次结果: {}, 执行次数: {}", result2, count.get());
        assertThat(result2).isEqualTo(result1);
        assertThat(count.get()).isEqualTo(1);
        logger.info("✓ 验证通过：泛型类型正确序列化和反序列化");
    }

    /**
     * 测试案例4: 异常处理
     */
    @Test
    @DisplayName("测试4: 异常处理 - 失败后允许重试")
    void testExceptionHandling_AllowRetryAfterFailure() {
        logger.info("\n========== 测试4: 异常处理 ==========");
        
        String operationId = "OP-ERROR-001";
        AtomicInteger attemptCount = new AtomicInteger(0);
        
        logger.info("操作ID: {}", operationId);
        
        // 第一次调用 - 模拟失败
        logger.info("\n第一次调用 - 模拟业务逻辑失败");
        try {
            Idempotency.makeIdempotent(
                    operationId,
                    () -> {
                        attemptCount.incrementAndGet();
                        logger.error("业务逻辑执行失败，尝试次数: {}", attemptCount.get());
                        throw new RuntimeException("业务处理失败");
                    },
                    String.class
            );
        } catch (RuntimeException e) {
            logger.info("第一次调用失败，尝试次数: {}", attemptCount.get());
            assertThat(attemptCount.get()).isEqualTo(1);
        }
        
        // 第二次调用 - 应该允许重试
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
        assertThat(result).contains(operationId);
        assertThat(attemptCount.get()).isEqualTo(2);
        logger.info("✓ 验证通过：失败后记录被清理，允许重试并最终成功");
    }

    // 辅助方法
    private PaymentResponse processPayment(PaymentRequest request) {
        logger.debug("处理支付请求: {}", request.getOrderId());
        PaymentResponse response = new PaymentResponse();
        response.setTransactionId("TXN-" + System.currentTimeMillis());
        response.setOrderId(request.getOrderId());
        response.setStatus("SUCCESS");
        return response;
    }

    // 测试用的数据模型
    static class PaymentRequest {
        private String orderId;
        private double amount;

        public PaymentRequest(String orderId, double amount) {
            this.orderId = orderId;
            this.amount = amount;
        }

        public String getOrderId() { return orderId; }
        public double getAmount() { return amount; }
    }

    static class PaymentResponse {
        private String transactionId;
        private String orderId;
        private String status;

        public String getTransactionId() { return transactionId; }
        public void setTransactionId(String transactionId) { this.transactionId = transactionId; }
        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }
}
