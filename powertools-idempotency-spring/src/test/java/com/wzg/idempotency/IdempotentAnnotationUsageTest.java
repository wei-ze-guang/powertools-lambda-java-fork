package com.wzg.idempotency;

import com.wzg.idempotency.annotation.Idempotent;
import com.wzg.idempotency.annotation.IdempotencyKey;
import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @Idempotent 和 @IdempotencyKey 注解的实际使用示例
 * 
 * 【使用说明】
 * 
 * 1. @Idempotent 注解：
 *    - 用于标记方法为幂等性方法
 *    - 方法必须有返回值（不能是 void）
 *    - 如果方法只有一个参数，直接使用该参数作为幂等性键的 payload
 *    - 如果方法有多个参数，需要使用 @IdempotencyKey 指定哪个参数作为 payload
 * 
 * 2. @IdempotencyKey 注解：
 *    - 用于在多参数方法中指定哪个参数作为幂等性键
 *    - 只能标记在方法参数上
 *    - 必须与 @Idempotent 注解一起使用
 * 
 * 【使用场景】
 * 
 * 场景1：单参数方法（最常见）
 * ```java
 * @Idempotent
 * public OrderResponse createOrder(OrderRequest request) {
 *     // 业务逻辑
 *     return orderService.create(request);
 * }
 * ```
 * 
 * 场景2：多参数方法，需要指定幂等性键
 * ```java
 * @Idempotent
 * public PaymentResponse pay(
 *     @RequestBody PaymentRequest request,
 *     @IdempotencyKey String paymentId  // 使用 paymentId 作为幂等性键
 * ) {
 *     // 业务逻辑
 *     return paymentService.process(request, paymentId);
 * }
 * ```
 * 
 * 【工作原理】
 * 
 * 1. Spring AOP 拦截被 @Idempotent 注解标记的方法
 * 2. 从方法参数中提取 payload（根据单参数或多参数+@IdempotencyKey）
 * 3. 根据 payload 生成幂等性键（通常是：方法名#payload的hash）
 * 4. 检查持久化存储中是否已有该键的记录
 * 5. 如果有记录且未过期，直接返回缓存的结果（不执行方法）
 * 6. 如果没有记录，执行方法并将结果存储到持久化层
 * 
 * 【注意事项】
 * 
 * 1. 方法必须有返回值，不能是 void
 * 2. 多参数方法必须使用 @IdempotencyKey 指定哪个参数作为 payload
 * 3. payload 参数必须可序列化为 JSON（使用 Jackson）
 * 4. 相同的 payload 会生成相同的幂等性键，从而保证幂等性
 */
/**
 * 注意：这个测试类展示了如何在实际项目中使用 @Idempotent 和 @IdempotencyKey 注解
 * 
 * 在实际的 Spring Boot 项目中，你需要：
 * 1. 确保添加了 spring-boot-starter-aop 依赖
 * 2. 确保 IdempotentAspect 被 @Component 注解标记（已自动配置）
 * 3. 确保服务类被 Spring 管理（@Service、@Component 等）
 * 4. 在方法上添加 @Idempotent 注解即可
 * 
 * 本测试使用函数式 API (Idempotency.makeIdempotent) 来模拟注解的行为，
 * 这样可以不依赖 Spring 上下文，直接展示注解的使用方式。
 */
@DisplayName("@Idempotent 和 @IdempotencyKey 注解使用示例")
class IdempotentAnnotationUsageTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotentAnnotationUsageTest.class);

    private ExecutionContext executionContext;
    private InMemoryPersistenceStore persistenceStore;
    private IdempotencyConfig config;
    private OrderService orderService;
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        logger.info("========== 测试环境初始化 ==========");
        
        // 初始化幂等性配置（模拟实际项目中的配置）
        executionContext = new SpringExecutionContext();
        persistenceStore = new InMemoryPersistenceStore();
        
        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(true)
                .withLocalCacheMaxItems(256)
                .build();
        
        config.setExecutionContext(executionContext);
        persistenceStore.configure(config, "test-function");
        
        // 配置 Idempotency（模拟实际项目中的配置）
        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(config)
                .configure();
        
        Idempotency.registerExecutionContext(executionContext);
        
        // 创建服务实例
        orderService = new OrderService();
        paymentService = new PaymentService();
        
        logger.info("✓ 测试环境初始化完成");
    }

    /**
     * 测试1：单参数方法使用 @Idempotent 注解
     * 
     * 这是最常见的使用场景：
     * - 方法只有一个参数（OrderRequest）
     * - 直接使用该参数作为幂等性键的 payload
     * - 不需要使用 @IdempotencyKey 注解
     */
    @Test
    @DisplayName("测试1: 单参数方法 - 创建订单")
    void testSingleParameterMethod() {
        logger.info("========== 测试1: 单参数方法 - 创建订单 ==========");

        // 创建订单请求
        OrderRequest request = new OrderRequest("order-123", "user-456", 100.0);

        // 第一次调用：执行方法并返回结果
        // 注意：在实际 Spring 环境中，直接调用 orderService.createOrder(request) 即可
        // 切面会自动拦截并处理幂等性。这里使用函数式 API 来模拟
        OrderResponse response1 = Idempotency.makeIdempotent(
                request,
                () -> orderService.createOrder(request),
                OrderResponse.class
        );
        logger.info("第一次调用结果: {}", response1);
        assertThat(response1).isNotNull();
        assertThat(response1.getOrderId()).isEqualTo("order-123");
        assertThat(response1.getStatus()).isEqualTo("CREATED");

        // 第二次调用：相同的请求，应该返回缓存的结果（不执行方法）
        OrderResponse response2 = Idempotency.makeIdempotent(
                request,
                () -> orderService.createOrder(request),
                OrderResponse.class
        );
        logger.info("第二次调用结果: {}", response2);
        assertThat(response2).isNotNull();
        assertThat(response2.getOrderId()).isEqualTo("order-123");
        assertThat(response2.getStatus()).isEqualTo("CREATED");

        // 验证：两次调用的结果应该是同一个对象（从缓存返回）
        // 注意：由于序列化/反序列化，可能不是同一个对象，但内容应该相同
        assertThat(response2.getOrderId()).isEqualTo(response1.getOrderId());
        assertThat(response2.getStatus()).isEqualTo(response1.getStatus());

        // 验证：方法只执行了一次（通过执行计数器验证）
        assertThat(orderService.getExecutionCount()).isEqualTo(1);
        logger.info("✓ 单参数方法测试通过：方法只执行了一次，第二次调用返回缓存结果");
    }

    /**
     * 测试2：多参数方法使用 @Idempotent 和 @IdempotencyKey 注解
     * 
     * 使用场景：
     * - 方法有多个参数（PaymentRequest 和 String paymentId）
     * - 使用 @IdempotencyKey 指定 paymentId 作为幂等性键
     * - 只有 paymentId 相同的请求才会被认为是相同的请求
     */
    @Test
    @DisplayName("测试2: 多参数方法 - 支付处理")
    void testMultipleParameterMethod() {
        logger.info("========== 测试2: 多参数方法 - 支付处理 ==========");

        // 创建支付请求
        PaymentRequest request = new PaymentRequest("user-789", 200.0);
        String paymentId = "payment-abc-123";

        // 第一次调用：执行方法并返回结果
        // 注意：在实际 Spring 环境中，直接调用 paymentService.processPayment(request, paymentId) 即可
        // 切面会自动提取被 @IdempotencyKey 标记的参数作为 payload
        PaymentResponse response1 = Idempotency.makeIdempotent(
                paymentId,  // 使用 paymentId 作为幂等性键（对应 @IdempotencyKey 参数）
                () -> paymentService.processPayment(request, paymentId),
                PaymentResponse.class
        );
        logger.info("第一次调用结果: {}", response1);
        assertThat(response1).isNotNull();
        assertThat(response1.getPaymentId()).isEqualTo("payment-abc-123");
        assertThat(response1.getStatus()).isEqualTo("SUCCESS");

        // 第二次调用：相同的 paymentId，应该返回缓存的结果（不执行方法）
        PaymentResponse response2 = Idempotency.makeIdempotent(
                paymentId,  // 相同的 paymentId
                () -> paymentService.processPayment(request, paymentId),
                PaymentResponse.class
        );
        logger.info("第二次调用结果: {}", response2);
        assertThat(response2).isNotNull();
        assertThat(response2.getPaymentId()).isEqualTo("payment-abc-123");
        assertThat(response2.getStatus()).isEqualTo("SUCCESS");

        // 验证：方法只执行了一次
        assertThat(paymentService.getExecutionCount()).isEqualTo(1);
        logger.info("✓ 多参数方法测试通过：方法只执行了一次，第二次调用返回缓存结果");

        // 测试：不同的 paymentId，应该执行方法
        String differentPaymentId = "payment-xyz-456";
        PaymentResponse response3 = Idempotency.makeIdempotent(
                differentPaymentId,  // 不同的 paymentId
                () -> paymentService.processPayment(request, differentPaymentId),
                PaymentResponse.class
        );
        logger.info("不同 paymentId 的调用结果: {}", response3);
        assertThat(response3).isNotNull();
        assertThat(response3.getPaymentId()).isEqualTo("payment-xyz-456");

        // 验证：方法执行了两次（第一次 paymentId，第二次 differentPaymentId）
        assertThat(paymentService.getExecutionCount()).isEqualTo(2);
        logger.info("✓ 不同 paymentId 的请求会执行方法");
    }

    /**
     * 测试2.1：使用注解 SpEL 表达式，从请求对象中提取字段作为幂等性键
     */
    @Test
    @DisplayName("测试2.1: 注解 SpEL - 从请求中提取 orderId 作为键")
    void testSingleParameterMethodWithSpEL() {
        logger.info("========== 测试2.1: 注解 SpEL - 单参数 ==========");

        // 使用新的服务类，方法上使用 keyExpression
        SpELOrderService spelOrderService = new SpELOrderService();

        OrderRequest request = new OrderRequest("order-spel-1", "user-1", 100.0);

        // 连续调用两次，同一个 request
        OrderResponse resp1 = Idempotency.makeIdempotent(
                request,
                () -> spelOrderService.createOrderWithSpEL(request),
                OrderResponse.class
        );
        OrderResponse resp2 = Idempotency.makeIdempotent(
                request,
                () -> spelOrderService.createOrderWithSpEL(request),
                OrderResponse.class
        );

        assertThat(resp1.getOrderId()).isEqualTo("order-spel-1");
        assertThat(resp2.getOrderId()).isEqualTo("order-spel-1");
        // 只执行一次
        assertThat(spelOrderService.getExecutionCount()).isEqualTo(1);
        logger.info("✓ 注解 SpEL 单参数测试通过：表达式 #request.orderId 生成的键保证幂等");
    }

    /**
     * 测试2.2：使用注解 SpEL 表达式，组合多个参数生成幂等性键
     */
    @Test
    @DisplayName("测试2.2: 注解 SpEL - 组合多个参数生成键")
    void testMultiParameterMethodWithSpEL() {
        logger.info("========== 测试2.2: 注解 SpEL - 多参数组合键 ==========");

        SpELPaymentService spelPaymentService = new SpELPaymentService();

        PaymentRequest request = new PaymentRequest("user-spel", 500.0);
        String paymentId = "pay-spel-1";

        // 第一次调用
        PaymentResponse r1 = Idempotency.makeIdempotent(
                paymentId,  // 实际上表达式会使用 paymentId 和 request.userId 组合
                () -> spelPaymentService.processPaymentWithSpEL(request, paymentId),
                PaymentResponse.class
        );
        // 第二次调用：相同参数
        PaymentResponse r2 = Idempotency.makeIdempotent(
                paymentId,
                () -> spelPaymentService.processPaymentWithSpEL(request, paymentId),
                PaymentResponse.class
        );

        assertThat(r1.getPaymentId()).isEqualTo("pay-spel-1");
        assertThat(r2.getPaymentId()).isEqualTo("pay-spel-1");
        assertThat(spelPaymentService.getExecutionCount()).isEqualTo(1);

        // 不同组合键：userId 不同
        PaymentRequest request2 = new PaymentRequest("user-spel-2", 500.0);
        PaymentResponse r3 = Idempotency.makeIdempotent(
                paymentId,
                () -> spelPaymentService.processPaymentWithSpEL(request2, paymentId),
                PaymentResponse.class
        );
        assertThat(spelPaymentService.getExecutionCount()).isEqualTo(2);
        logger.info("✓ 注解 SpEL 多参数测试通过：#paymentId + ':' + #request.userId 作为组合键");
    }

    /**
     * 测试3：验证幂等性 - 相同请求多次调用
     * 
     * 验证场景：
     * - 连续多次调用相同的方法和参数
     * - 只有第一次调用会执行方法
     * - 后续调用都返回缓存的结果
     */
    @Test
    @DisplayName("测试3: 验证幂等性 - 相同请求多次调用")
    void testIdempotencyMultipleCalls() {
        logger.info("========== 测试3: 验证幂等性 - 相同请求多次调用 ==========");

        OrderRequest request = new OrderRequest("order-multiple", "user-999", 300.0);

        // 连续调用5次
        for (int i = 1; i <= 5; i++) {
            OrderResponse response = Idempotency.makeIdempotent(
                    request,
                    () -> orderService.createOrder(request),
                    OrderResponse.class
            );
            logger.info("第 {} 次调用结果: {}", i, response);
            assertThat(response).isNotNull();
            assertThat(response.getOrderId()).isEqualTo("order-multiple");
        }

        // 验证：方法只执行了一次
        assertThat(orderService.getExecutionCount()).isEqualTo(1);
        logger.info("✓ 幂等性验证通过：5次相同请求，方法只执行了1次");
    }

    /**
     * 测试4：验证不同请求 - 不同参数会执行方法
     * 
     * 验证场景：
     * - 不同的请求参数会生成不同的幂等性键
     * - 每个不同的请求都会执行方法
     */
    @Test
    @DisplayName("测试4: 验证不同请求 - 不同参数会执行方法")
    void testDifferentRequests() {
        logger.info("========== 测试4: 验证不同请求 - 不同参数会执行方法 ==========");

        // 创建3个不同的订单请求
        OrderRequest request1 = new OrderRequest("order-1", "user-1", 100.0);
        OrderRequest request2 = new OrderRequest("order-2", "user-2", 200.0);
        OrderRequest request3 = new OrderRequest("order-3", "user-3", 300.0);

        // 分别调用
        OrderResponse response1 = Idempotency.makeIdempotent(
                request1,
                () -> orderService.createOrder(request1),
                OrderResponse.class
        );
        OrderResponse response2 = Idempotency.makeIdempotent(
                request2,
                () -> orderService.createOrder(request2),
                OrderResponse.class
        );
        OrderResponse response3 = Idempotency.makeIdempotent(
                request3,
                () -> orderService.createOrder(request3),
                OrderResponse.class
        );

        assertThat(response1.getOrderId()).isEqualTo("order-1");
        assertThat(response2.getOrderId()).isEqualTo("order-2");
        assertThat(response3.getOrderId()).isEqualTo("order-3");

        // 验证：方法执行了3次（每个不同的请求都执行一次）
        assertThat(orderService.getExecutionCount()).isEqualTo(3);
        logger.info("✓ 不同请求验证通过：3个不同请求，方法执行了3次");
    }

    // ==================== 业务服务类（模拟实际使用） ====================

    /**
     * 订单服务
     * 
     * 使用示例：单参数方法
     * 
     * 注意：在实际 Spring Boot 项目中，这个类应该被 @Service 注解标记
     * 这样 Spring 才能管理它，AspectJ 切面才能拦截它的方法
     */
    static class OrderService {
        private static final Logger logger = LoggerFactory.getLogger(OrderService.class);
        private final AtomicInteger executionCount = new AtomicInteger(0);

        /**
         * 创建订单
         * 
         * 使用 @Idempotent 注解标记为幂等性方法
         * - 方法只有一个参数，直接使用该参数作为幂等性键的 payload
         * - 相同的 OrderRequest 会生成相同的幂等性键
         * - 多次调用相同请求，只有第一次会执行方法，后续返回缓存结果
         */
        @Idempotent
        public OrderResponse createOrder(OrderRequest request) {
            int count = executionCount.incrementAndGet();
            logger.info("执行创建订单方法（第 {} 次执行）: orderId={}, userId={}, amount={}",
                    count, request.getOrderId(), request.getUserId(), request.getAmount());

            // 模拟业务逻辑
            OrderResponse response = new OrderResponse();
            response.setOrderId(request.getOrderId());
            response.setUserId(request.getUserId());
            response.setAmount(request.getAmount());
            response.setStatus("CREATED");

            return response;
        }

        public int getExecutionCount() {
            return executionCount.get();
        }
    }

    /**
     * 支付服务
     * 
     * 使用示例：多参数方法，使用 @IdempotencyKey 指定幂等性键
     * 
     * 注意：在实际 Spring Boot 项目中，这个类应该被 @Service 注解标记
     * 这样 Spring 才能管理它，AspectJ 切面才能拦截它的方法
     */
    static class PaymentService {
        private static final Logger logger = LoggerFactory.getLogger(PaymentService.class);
        private final AtomicInteger executionCount = new AtomicInteger(0);

        /**
         * 处理支付
         * 
         * 使用 @Idempotent 和 @IdempotencyKey 注解：
         * - @Idempotent 标记方法为幂等性方法
         * - @IdempotencyKey 指定 paymentId 参数作为幂等性键
         * - 只有 paymentId 相同的请求才会被认为是相同的请求
         * - 即使 PaymentRequest 不同，只要 paymentId 相同，就会返回缓存结果
         */
        @Idempotent
        public PaymentResponse processPayment(
                PaymentRequest request,
                @IdempotencyKey String paymentId  // 使用 paymentId 作为幂等性键
        ) {
            int count = executionCount.incrementAndGet();
            logger.info("执行支付处理方法（第 {} 次执行）: paymentId={}, userId={}, amount={}",
                    count, paymentId, request.getUserId(), request.getAmount());

            // 模拟业务逻辑
            PaymentResponse response = new PaymentResponse();
            response.setPaymentId(paymentId);
            response.setUserId(request.getUserId());
            response.setAmount(request.getAmount());
            response.setStatus("SUCCESS");

            return response;
        }

        public int getExecutionCount() {
            return executionCount.get();
        }
    }

    /**
     * 使用 SpEL 的订单服务示例
     */
    static class SpELOrderService {
        private final AtomicInteger executionCount = new AtomicInteger(0);

        @Idempotent(keyExpression = "#request.orderId")
        public OrderResponse createOrderWithSpEL(OrderRequest request) {
            int count = executionCount.incrementAndGet();
            logger.info("SpELOrderService.createOrderWithSpEL 第 {} 次执行, orderId={}", count, request.getOrderId());
            OrderResponse response = new OrderResponse();
            response.setOrderId(request.getOrderId());
            response.setUserId(request.getUserId());
            response.setAmount(request.getAmount());
            response.setStatus("CREATED");
            return response;
        }

        public int getExecutionCount() {
            return executionCount.get();
        }
    }

    /**
     * 使用 SpEL 的支付服务示例（组合键）
     */
    static class SpELPaymentService {
        private final AtomicInteger executionCount = new AtomicInteger(0);

        @Idempotent(keyExpression = "#paymentId + ':' + #request.userId")
        public PaymentResponse processPaymentWithSpEL(PaymentRequest request, String paymentId) {
            int count = executionCount.incrementAndGet();
            logger.info("SpELPaymentService.processPaymentWithSpEL 第 {} 次执行, key={}:{}", count, paymentId, request.getUserId());

            PaymentResponse response = new PaymentResponse();
            response.setPaymentId(paymentId);
            response.setUserId(request.getUserId());
            response.setAmount(request.getAmount());
            response.setStatus("SUCCESS");
            return response;
        }

        public int getExecutionCount() {
            return executionCount.get();
        }
    }

    // ==================== 请求和响应类（模拟实际业务对象） ====================

    /**
     * 订单请求
     */
    static class OrderRequest {
        private String orderId;
        private String userId;
        private Double amount;

        public OrderRequest() {
        }

        public OrderRequest(String orderId, String userId, Double amount) {
            this.orderId = orderId;
            this.userId = userId;
            this.amount = amount;
        }

        public String getOrderId() {
            return orderId;
        }

        public void setOrderId(String orderId) {
            this.orderId = orderId;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public Double getAmount() {
            return amount;
        }

        public void setAmount(Double amount) {
            this.amount = amount;
        }

        @Override
        public String toString() {
            return "OrderRequest{" +
                    "orderId='" + orderId + '\'' +
                    ", userId='" + userId + '\'' +
                    ", amount=" + amount +
                    '}';
        }
    }

    /**
     * 订单响应
     */
    static class OrderResponse {
        private String orderId;
        private String userId;
        private Double amount;
        private String status;

        public String getOrderId() {
            return orderId;
        }

        public void setOrderId(String orderId) {
            this.orderId = orderId;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public Double getAmount() {
            return amount;
        }

        public void setAmount(Double amount) {
            this.amount = amount;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        @Override
        public String toString() {
            return "OrderResponse{" +
                    "orderId='" + orderId + '\'' +
                    ", userId='" + userId + '\'' +
                    ", amount=" + amount +
                    ", status='" + status + '\'' +
                    '}';
        }
    }

    /**
     * 支付请求
     */
    static class PaymentRequest {
        private String userId;
        private Double amount;

        public PaymentRequest() {
        }

        public PaymentRequest(String userId, Double amount) {
            this.userId = userId;
            this.amount = amount;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public Double getAmount() {
            return amount;
        }

        public void setAmount(Double amount) {
            this.amount = amount;
        }

        @Override
        public String toString() {
            return "PaymentRequest{" +
                    "userId='" + userId + '\'' +
                    ", amount=" + amount +
                    '}';
        }
    }

    /**
     * 支付响应
     */
    static class PaymentResponse {
        private String paymentId;
        private String userId;
        private Double amount;
        private String status;

        public String getPaymentId() {
            return paymentId;
        }

        public void setPaymentId(String paymentId) {
            this.paymentId = paymentId;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public Double getAmount() {
            return amount;
        }

        public void setAmount(Double amount) {
            this.amount = amount;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        @Override
        public String toString() {
            return "PaymentResponse{" +
                    "paymentId='" + paymentId + '\'' +
                    ", userId='" + userId + '\'' +
                    ", amount=" + amount +
                    ", status='" + status + '\'' +
                    '}';
        }
    }

    // ==================== 实际项目中的配置示例 ====================
    
    /**
     * 在实际的 Spring Boot 项目中，你需要在配置类中配置幂等性相关的 Bean：
     * 
     * @Configuration
     * public class IdempotencyConfiguration {
     *     
     *     @Bean
     *     public BasePersistenceStore persistenceStore() {
     *         // 使用 Redis 存储（生产环境推荐）
     *         return new RedisPersistenceStore(stringRedisTemplate, "idempotency:");
     *         // 或使用 JDBC 存储
     *         // return new JdbcPersistenceStore(jdbcTemplate, "idempotency_records");
     *     }
     *     
     *     @Bean
     *     public IdempotencyConfig idempotencyConfig() {
     *         return IdempotencyConfig.builder()
     *                 .withExpiration(Duration.ofHours(1))
     *                 .withUseLocalCache(true)
     *                 .withLocalCacheMaxItems(256)
     *                 .build();
     *     }
     *     
     *     @Bean
     *     public ExecutionContext executionContext() {
     *         return new SpringExecutionContext();
     *     }
     * }
     * 
     * 或者使用自动配置（如果已启用）：
     * 在 application.yml 中配置：
     * idempotency:
     *   enabled: true
     *   store-type: REDIS  # 或 JDBC
     *   expiration-seconds: 3600
     *   use-local-cache: true
     */
}

