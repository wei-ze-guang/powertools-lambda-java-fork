package com.wzg.idempotency;

import com.fasterxml.jackson.databind.JsonNode;
import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.SpringExecutionContext;
import com.wzg.idempotency.core.JsonConfig;
import com.wzg.idempotency.persistence.InMemoryPersistenceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

/**
 * 载荷打印测试
 * 
 * 用于演示和打印载荷（Payload）的内容
 * 帮助理解载荷是如何被提取和使用的
 */
@DisplayName("载荷打印测试")
class PayloadPrintTest {

    private static final Logger logger = LoggerFactory.getLogger(PayloadPrintTest.class);

    private ExecutionContext executionContext;
    private InMemoryPersistenceStore persistenceStore;
    private IdempotencyConfig config;

    @BeforeEach
    void setUp() {
        logger.info("========== 载荷打印测试环境初始化 ==========");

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
     * 测试1：打印单参数方法的载荷
     */
    @Test
    @DisplayName("测试1：打印单参数方法的载荷")
    void testPrintPayload_SingleParameter() {
        logger.info("\n========== 测试1：单参数方法的载荷 ==========");

        // 创建请求对象
        PaymentRequest request = new PaymentRequest();
        request.setUserId("user123");
        request.setOrderId("order456");
        request.setAmount(100.0);
        request.setPaymentId("pay789");

        logger.info("原始请求对象：");
        logger.info("  userId: {}", request.getUserId());
        logger.info("  orderId: {}", request.getOrderId());
        logger.info("  amount: {}", request.getAmount());
        logger.info("  paymentId: {}", request.getPaymentId());

        // 转换为载荷（JsonNode）
        JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(request);

        logger.info("\n载荷（Payload）内容：");
        logger.info("  JSON格式: {}", payload.toString());
        logger.info("  载荷类型: {}", payload.getClass().getSimpleName());
        logger.info("  是否为对象: {}", payload.isObject());
        logger.info("  字段数量: {}", payload.size());

        logger.info("\n载荷的各个字段：");
        payload.fieldNames().forEachRemaining(fieldName -> {
            JsonNode fieldValue = payload.get(fieldName);
            logger.info("  {} = {} (类型: {})", 
                    fieldName, 
                    fieldValue.asText(), 
                    fieldValue.getNodeType());
        });

        // 使用幂等性处理
        String result = Idempotency.makeIdempotent(
                request,  // 载荷
                () -> {
                    logger.info("执行业务逻辑...");
                    return "Payment processed: " + request.getPaymentId();
                },
                String.class
        );

        logger.info("\n处理结果: {}", result);
        logger.info("✓ 测试完成：载荷已打印");
    }

    /**
     * 测试2：打印多参数方法的载荷（使用 @IdempotencyKey）
     */
    @Test
    @DisplayName("测试2：打印多参数方法的载荷")
    void testPrintPayload_MultipleParameters() {
        logger.info("\n========== 测试2：多参数方法的载荷 ==========");

        // 模拟多参数方法
        String userId = "user123";
        OrderRequest orderRequest = new OrderRequest();
        orderRequest.setOrderId("order456");
        orderRequest.setProductId("prod789");
        orderRequest.setQuantity(2);
        orderRequest.setAmount(200.0);
        String otherParam = "other-value";

        logger.info("方法参数：");
        logger.info("  userId: {} (不是载荷)", userId);
        logger.info("  orderRequest: {} (这是载荷 ✅)", orderRequest);
        logger.info("  otherParam: {} (不是载荷)", otherParam);

        // 只有被 @IdempotencyKey 标记的参数才是载荷
        // 这里我们手动提取 orderRequest 作为载荷
        JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(orderRequest);

        logger.info("\n载荷（Payload）内容：");
        logger.info("  JSON格式: {}", payload.toString());
        logger.info("  注意：只有 orderRequest 被包含在载荷中");

        logger.info("\n载荷的各个字段：");
        payload.fieldNames().forEachRemaining(fieldName -> {
            JsonNode fieldValue = payload.get(fieldName);
            logger.info("  {} = {}", fieldName, fieldValue.asText());
        });

        // 使用幂等性处理
        String result = Idempotency.makeIdempotent(
                orderRequest,  // 载荷（只有 orderRequest）
                () -> {
                    logger.info("执行业务逻辑...");
                    return "Order processed: " + orderRequest.getOrderId();
                },
                String.class
        );

        logger.info("\n处理结果: {}", result);
        logger.info("✓ 测试完成：载荷已打印");
    }

    /**
     * 测试3：打印复杂对象的载荷
     */
    @Test
    @DisplayName("测试3：打印复杂对象的载荷")
    void testPrintPayload_ComplexObject() {
        logger.info("\n========== 测试3：复杂对象的载荷 ==========");

        // 创建复杂的嵌套对象
        ComplexRequest complexRequest = new ComplexRequest();
        complexRequest.setUserId("user123");
        complexRequest.setOrderId("order456");
        
        ComplexRequest.Address address = new ComplexRequest.Address();
        address.setCity("Beijing");
        address.setStreet("Main Street");
        address.setZipCode("100000");
        complexRequest.setAddress(address);
        
        ComplexRequest.Item item1 = new ComplexRequest.Item();
        item1.setProductId("prod1");
        item1.setQuantity(2);
        item1.setPrice(50.0);
        
        ComplexRequest.Item item2 = new ComplexRequest.Item();
        item2.setProductId("prod2");
        item2.setQuantity(1);
        item2.setPrice(100.0);
        
        complexRequest.setItems(java.util.Arrays.asList(item1, item2));

        logger.info("复杂请求对象：");
        logger.info("  userId: {}", complexRequest.getUserId());
        logger.info("  orderId: {}", complexRequest.getOrderId());
        logger.info("  address: {}", complexRequest.getAddress());
        logger.info("  items: {}", complexRequest.getItems());

        // 转换为载荷
        JsonNode payload = JsonConfig.get().getObjectMapper().valueToTree(complexRequest);

        logger.info("\n载荷（Payload）内容：");
        try {
            logger.info("  JSON格式（美化）: \n{}", 
                    JsonConfig.get().getObjectMapper().writerWithDefaultPrettyPrinter()
                            .writeValueAsString(complexRequest));
        } catch (Exception e) {
            logger.warn("无法美化JSON: {}", e.getMessage());
            logger.info("  JSON格式: {}", payload.toString());
        }

        logger.info("\n载荷结构分析：");
        logger.info("  根节点类型: {}", payload.getNodeType());
        logger.info("  是否为对象: {}", payload.isObject());
        java.util.List<String> fieldNames = new java.util.ArrayList<>();
        payload.fieldNames().forEachRemaining(fieldNames::add);
        logger.info("  顶级字段: {}", fieldNames);

        // 打印嵌套字段
        if (payload.has("address")) {
            JsonNode addressNode = payload.get("address");
            logger.info("\n  address 字段：");
            addressNode.fieldNames().forEachRemaining(fieldName -> {
                logger.info("    {} = {}", fieldName, addressNode.get(fieldName).asText());
            });
        }

        if (payload.has("items")) {
            JsonNode itemsNode = payload.get("items");
            logger.info("\n  items 字段（数组，共{}项）：", itemsNode.size());
            for (int i = 0; i < itemsNode.size(); i++) {
                JsonNode itemNode = itemsNode.get(i);
                logger.info("    项目 {}: {}", i + 1, itemNode.toString());
            }
        }

        // 使用幂等性处理
        String result = Idempotency.makeIdempotent(
                complexRequest,
                () -> {
                    logger.info("执行业务逻辑...");
                    return "Complex order processed: " + complexRequest.getOrderId();
                },
                String.class
        );

        logger.info("\n处理结果: {}", result);
        logger.info("✓ 测试完成：复杂载荷已打印");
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

    static class ComplexRequest {
        private String userId;
        private String orderId;
        private Address address;
        private java.util.List<Item> items;

        // getters and setters
        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }
        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public Address getAddress() { return address; }
        public void setAddress(Address address) { this.address = address; }
        public java.util.List<Item> getItems() { return items; }
        public void setItems(java.util.List<Item> items) { this.items = items; }

        static class Address {
            private String city;
            private String street;
            private String zipCode;

            public String getCity() { return city; }
            public void setCity(String city) { this.city = city; }
            public String getStreet() { return street; }
            public void setStreet(String street) { this.street = street; }
            public String getZipCode() { return zipCode; }
            public void setZipCode(String zipCode) { this.zipCode = zipCode; }

            @Override
            public String toString() {
                return String.format("Address{city='%s', street='%s', zipCode='%s'}", 
                        city, street, zipCode);
            }
        }

        static class Item {
            private String productId;
            private Integer quantity;
            private Double price;

            public String getProductId() { return productId; }
            public void setProductId(String productId) { this.productId = productId; }
            public Integer getQuantity() { return quantity; }
            public void setQuantity(Integer quantity) { this.quantity = quantity; }
            public Double getPrice() { return price; }
            public void setPrice(Double price) { this.price = price; }
        }
    }
}

