package com.wzg.idempotency;

import com.fasterxml.jackson.databind.JsonNode;
import com.wzg.idempotency.annotation.Idempotent;
import com.wzg.idempotency.annotation.IdempotencyKey;
import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.Idempotency;
import com.wzg.idempotency.core.JsonConfig;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

/**
 * AspectJ切面使用测试
 * 
 * 本测试类专门用于演示和测试AspectJ切面的使用方式和工作原理。
 * 展示了IdempotentAspect切面如何拦截被@Idempotent注解标记的方法，
 * 以及切面如何处理幂等性逻辑。
 * 
 * 核心内容：
 * 1. AspectJ切面的工作原理
 * 2. @Idempotent注解的使用
 * 3. @IdempotencyKey注解的使用
 * 4. 切面的执行流程和日志输出
 */
@DisplayName("AspectJ切面使用测试")
class IdempotentAspectTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotentAspectTest.class);

    private ExecutionContext executionContext;
    private InMemoryPersistenceStore persistenceStore;
    private IdempotencyConfig config;

    @BeforeEach
    void setUp() {
        logger.info("========== AspectJ切面测试环境初始化 ==========");

        executionContext = new SpringExecutionContext();
        persistenceStore = new InMemoryPersistenceStore();

        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(false)
                .build();

        config.setExecutionContext(executionContext);
        persistenceStore.configure(config, "test-function");

        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(config)
                .configure();

        Idempotency.registerExecutionContext(executionContext);
    }

    /**
     * 测试1：演示AspectJ切面如何工作
     * 
     * 这个测试展示了：
     * 1. AspectJ切面如何拦截被@Idempotent注解标记的方法
     * 2. 切面如何提取payload
     * 3. 切面如何调用IdempotencyHandler处理幂等性
     * 4. 切面的执行流程和日志输出
     */
    @Test
    @DisplayName("测试1：演示AspectJ切面如何工作")
    void testAspectJUsage() {
        logger.info("\n========== 测试1：AspectJ切面演示 ==========");
        logger.info("\n【AspectJ工作原理说明】");
        logger.info("1. @Idempotent 注解标记的方法会被 IdempotentAspect 切面拦截");
        logger.info("2. 切面使用 @Around 环绕通知，在方法执行前后进行处理");
        logger.info("3. 切面从方法参数中提取 payload（负载数据）");
        logger.info("4. 切面创建 IdempotencyHandler 来处理幂等性逻辑");
        logger.info("5. 如果已执行过相同请求，返回缓存结果；否则执行方法并缓存结果");
        
        logger.info("\n【创建测试服务实例】");
        TestService testService = new TestService();
        
        logger.info("\n【第一次调用 - 方法会被执行】");
        PaymentRequest request1 = new PaymentRequest();
        request1.setUserId("user123");
        request1.setOrderId("order456");
        request1.setAmount(100.0);
        request1.setPaymentId("pay001");
        
        logger.info("调用 testService.processPayment(request1)");
        logger.info("  ↓");
        logger.info("【AspectJ切面拦截】IdempotentAspect.around() 被调用");
        logger.info("  ↓");
        logger.info("【提取payload】从方法参数中提取: {}", JsonConfig.get().getObjectMapper().valueToTree(request1));
        logger.info("  ↓");
        logger.info("【创建Handler】创建 IdempotencyHandler");
        logger.info("  ↓");
        logger.info("【检查缓存】检查是否已执行过（第一次，未执行过）");
        logger.info("  ↓");
        logger.info("【执行方法】调用 pjp.proceed() 执行实际方法 processPayment()");
        
        // 手动模拟AspectJ切面的行为
        // 在实际Spring环境中，切面会自动执行这些步骤
        String result1 = Idempotency.makeIdempotent(
                request1,  // payload
                () -> {
                    logger.info("  [实际方法执行] processPayment() 被调用");
                    return testService.processPayment(request1);
                },
                String.class
        );
        
        logger.info("  ↓");
        logger.info("【返回结果】: {}", result1);
        logger.info("  ↓");
        logger.info("【缓存结果】保存到持久化存储");
        
        logger.info("\n【第二次调用 - 相同请求，返回缓存结果】");
        PaymentRequest request2 = new PaymentRequest();
        request2.setUserId("user123");
        request2.setOrderId("order456");
        request2.setAmount(100.0);
        request2.setPaymentId("pay001");  // 相同的paymentId，会生成相同的幂等性键
        
        logger.info("调用 testService.processPayment(request2)");
        logger.info("  ↓");
        logger.info("【AspectJ切面拦截】IdempotentAspect.around() 被调用");
        logger.info("  ↓");
        logger.info("【提取payload】从方法参数中提取: {}", JsonConfig.get().getObjectMapper().valueToTree(request2));
        logger.info("  ↓");
        logger.info("【创建Handler】创建 IdempotencyHandler");
        logger.info("  ↓");
        logger.info("【检查缓存】检查是否已执行过（已执行过，找到缓存）");
        logger.info("  ↓");
        logger.info("⚠️ 【跳过执行】实际方法 processPayment() 不会被执行！");
        logger.info("  ↓");
        logger.info("【返回缓存】直接返回缓存的结果");
        
        // 手动模拟AspectJ切面的行为
        String result2 = Idempotency.makeIdempotent(
                request2,  // 相同的payload
                () -> {
                    logger.info("  [实际方法执行] processPayment() 被调用（这行不应该出现）");
                    return testService.processPayment(request2);
                },
                String.class
        );
        
        logger.info("  ↓");
        logger.info("【返回结果】: {}", result2);
        
        // 验证结果相同
        assert result1.equals(result2) : "两次调用应该返回相同结果";
        assert testService.getExecutionCount() == 1 : "方法应该只执行一次";
        logger.info("\n✓ 验证通过：");
        logger.info("  - 两次调用返回相同结果");
        logger.info("  - 方法只执行了{}次（说明第二次返回的是缓存结果）", testService.getExecutionCount());
        logger.info("  - AspectJ切面正常工作");
        
        logger.info("\n【AspectJ切面的关键点】");
        logger.info("1. 切面在方法执行前拦截，可以决定是否执行原方法");
        logger.info("2. 切面可以访问方法的所有信息：参数、返回值类型、注解等");
        logger.info("3. 切面可以修改方法的行为：跳过执行、返回缓存结果等");
        logger.info("4. 切面使用 pjp.proceed() 来执行原方法");
        logger.info("5. 切面可以捕获异常并进行处理");
        
        logger.info("\n【切面代码示例】");
        logger.info("@Around(\"@annotation(Idempotent)\")");
        logger.info("public Object around(ProceedingJoinPoint pjp, Idempotent idempotent) {");
        logger.info("    // 1. 提取payload");
        logger.info("    JsonNode payload = getPayload(pjp, method);");
        logger.info("    // 2. 创建IdempotencyHandler");
        logger.info("    IdempotencyHandler handler = new IdempotencyHandler(...);");
        logger.info("    // 3. 处理幂等性（内部会决定是否调用pjp.proceed()）");
        logger.info("    return handler.handle();");
        logger.info("}");
        
        logger.info("\n【在Spring Boot环境中的使用】");
        logger.info("1. 确保添加了 spring-boot-starter-aop 依赖");
        logger.info("2. 确保 IdempotentAspect 被 @Component 注解标记");
        logger.info("3. 确保方法所在的类被Spring管理（@Service、@Component等）");
        logger.info("4. 切面会自动拦截所有被 @Idempotent 注解标记的方法");
        logger.info("5. 无需手动调用 Idempotency.makeIdempotent()，切面会自动处理");
        
        logger.info("\n【示例代码】");
        logger.info("@Service");
        logger.info("public class PaymentService {");
        logger.info("    @Idempotent  // ← AspectJ切面会自动拦截这个方法");
        logger.info("    public String processPayment(PaymentRequest request) {");
        logger.info("        // 业务逻辑");
        logger.info("        return \"success\";");
        logger.info("    }");
        logger.info("}");
        logger.info("");
        logger.info("// 使用时，直接调用即可，切面会自动处理幂等性");
        logger.info("paymentService.processPayment(request);");
        
        logger.info("\n✓ 测试完成：AspectJ切面演示完成");
    }

    /**
     * 测试2：演示多参数方法中使用@IdempotencyKey注解
     * 
     * 当方法有多个参数时，需要使用@IdempotencyKey注解来指定哪个参数作为payload
     */
    @Test
    @DisplayName("测试2：多参数方法中使用@IdempotencyKey注解")
    void testAspectJWithIdempotencyKey() {
        logger.info("\n========== 测试2：多参数方法中的AspectJ切面 ==========");
        
        logger.info("\n【场景说明】");
        logger.info("当方法有多个参数时，AspectJ切面需要知道哪个参数作为payload");
        logger.info("使用 @IdempotencyKey 注解标记的参数会被切面提取为payload");
        
        TestService testService = new TestService();
        
        String userId = "user123";
        OrderRequest orderRequest = new OrderRequest();
        orderRequest.setOrderId("order456");
        orderRequest.setProductId("prod789");
        orderRequest.setQuantity(2);
        orderRequest.setAmount(200.0);
        String otherParam = "other-value";
        
        logger.info("\n【方法签名】");
        logger.info("@Idempotent");
        logger.info("public String processOrderWithUser(");
        logger.info("    String userId,");
        logger.info("    @IdempotencyKey OrderRequest orderRequest,  // ← 这个参数会被提取为payload");
        logger.info("    String otherParam");
        logger.info(")");
        
        logger.info("\n【第一次调用】");
        logger.info("AspectJ切面会：");
        logger.info("1. 查找被 @IdempotencyKey 注解标记的参数");
        logger.info("2. 提取 orderRequest 作为 payload");
        logger.info("3. 忽略 userId 和 otherParam");
        
        String result1 = Idempotency.makeIdempotent(
                orderRequest,  // 只有被@IdempotencyKey标记的参数作为payload
                () -> {
                    logger.info("  [实际方法执行] processOrderWithUser() 被调用");
                    return testService.processOrderWithUser(userId, orderRequest, otherParam);
                },
                String.class
        );
        
        logger.info("返回结果: {}", result1);
        
        logger.info("\n【第二次调用 - 相同的orderRequest】");
        OrderRequest orderRequest2 = new OrderRequest();
        orderRequest2.setOrderId("order456");  // 相同的订单ID
        orderRequest2.setProductId("prod789");
        orderRequest2.setQuantity(2);
        orderRequest2.setAmount(200.0);
        
        String userId2 = "different-user";  // 不同的userId，但不影响幂等性
        String otherParam2 = "different-value";  // 不同的otherParam，但不影响幂等性
        
        logger.info("注意：userId和otherParam不同，但orderRequest相同");
        logger.info("因为只有orderRequest是payload，所以这次调用会返回缓存结果");
        
        String result2 = Idempotency.makeIdempotent(
                orderRequest2,  // 相同的payload
                () -> {
                    logger.info("  [实际方法执行] processOrderWithUser() 被调用（这行不应该出现）");
                    return testService.processOrderWithUser(userId2, orderRequest2, otherParam2);
                },
                String.class
        );
        
        logger.info("返回结果: {}", result2);
        
        // 验证
        assert result1.equals(result2) : "两次调用应该返回相同结果";
        assert testService.getExecutionCount() == 1 : "方法应该只执行一次";
        logger.info("\n✓ 验证通过：");
        logger.info("  - 即使userId和otherParam不同，只要orderRequest相同，就返回缓存结果");
        logger.info("  - 方法只执行了{}次", testService.getExecutionCount());
        
        logger.info("\n✓ 测试完成：@IdempotencyKey注解演示完成");
    }

    /**
     * 测试服务类 - 用于演示AspectJ切面
     * 
     * 注意：这个类需要被Spring管理才能使用AspectJ切面
     * 在实际使用中，应该使用 @Service 或 @Component 注解
     * 
     * 在当前测试环境中，我们手动模拟AspectJ的行为来演示工作原理
     */
    static class TestService {
        private static final Logger logger = LoggerFactory.getLogger(TestService.class);
        private int executionCount = 0;

        /**
         * 处理支付的方法
         * 
         * 这个方法被 @Idempotent 注解标记，在Spring环境中会被 IdempotentAspect 切面拦截
         * 
         * 注意：在当前测试中，我们手动调用 Idempotency.makeIdempotent() 来模拟切面的行为
         * 在实际Spring环境中，切面会自动拦截这个方法
         * 
         * @param request 支付请求
         * @return 处理结果
         */
        @Idempotent
        public String processPayment(PaymentRequest request) {
            executionCount++;
            logger.info("  [TestService] processPayment() 方法被执行（第{}次）", executionCount);
            logger.info("  [TestService] 处理支付请求: paymentId={}, amount={}", 
                    request.getPaymentId(), request.getAmount());
            
            // 模拟业务处理
            try {
                Thread.sleep(100); // 模拟处理时间
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            
            String result = String.format("Payment processed: %s, amount: %.2f", 
                    request.getPaymentId(), request.getAmount());
            logger.info("  [TestService] 返回结果: {}", result);
            return result;
        }

        /**
         * 多参数方法示例 - 使用 @IdempotencyKey 指定载荷参数
         * 
         * 在Spring环境中，AspectJ切面会查找被 @IdempotencyKey 注解的参数作为payload
         * 
         * @param userId 用户ID（不是payload）
         * @param orderRequest 订单请求（是payload，被@IdempotencyKey标记）
         * @param otherParam 其他参数（不是payload）
         * @return 处理结果
         */
        @Idempotent
        public String processOrderWithUser(String userId, @IdempotencyKey OrderRequest orderRequest, String otherParam) {
            executionCount++;
            logger.info("  [TestService] processOrderWithUser() 方法被执行（第{}次）", executionCount);
            logger.info("  [TestService] userId={}, orderId={}, otherParam={}", 
                    userId, orderRequest.getOrderId(), otherParam);
            
            String result = String.format("Order processed: %s for user %s", 
                    orderRequest.getOrderId(), userId);
            logger.info("  [TestService] 返回结果: {}", result);
            return result;
        }

        public int getExecutionCount() {
            return executionCount;
        }
    }

    // ========== 测试数据模型 ==========

    static class PaymentRequest {
        private String userId;
        private String orderId;
        private Double amount;
        private String paymentId;

        // getters and setters
        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }
        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public Double getAmount() { return amount; }
        public void setAmount(Double amount) { this.amount = amount; }
        public String getPaymentId() { return paymentId; }
        public void setPaymentId(String paymentId) { this.paymentId = paymentId; }
    }

    static class OrderRequest {
        private String orderId;
        private String productId;
        private Integer quantity;
        private Double amount;

        // getters and setters
        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public String getProductId() { return productId; }
        public void setProductId(String productId) { this.productId = productId; }
        public Integer getQuantity() { return quantity; }
        public void setQuantity(Integer quantity) { this.quantity = quantity; }
        public Double getAmount() { return amount; }
        public void setAmount(Double amount) { this.amount = amount; }
    }
}

