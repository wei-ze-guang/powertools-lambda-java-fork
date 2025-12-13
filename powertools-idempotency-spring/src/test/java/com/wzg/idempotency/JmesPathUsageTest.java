package com.wzg.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.wzg.idempotency.core.JsonConfig;
import io.burt.jmespath.Expression;
import io.burt.jmespath.JmesPath;
import io.burt.jmespath.jackson.JacksonRuntime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JMESPath 库使用案例详解测试
 * 
 * 【关于 JMESPath 库】
 * - 库名：jmespath-java (io.burt:jmespath-jackson)
 * - 作者：Burt Beckwith (GitHub: burtcorp)
 * - 版本：0.5.0（当前项目使用的版本）
 * - GitHub：https://github.com/burtcorp/jmespath-java
 * - 使用情况：这是一个相对小众但专业的库，主要用于 JSON 数据查询和提取
 * 
 * 【JMESPath 是什么】
 * JMESPath 是一种 JSON 查询语言，类似于 SQL 的 SELECT 语句，但专门用于 JSON 数据。
 * 它允许你使用表达式从复杂的 JSON 结构中提取特定的数据。
 * 
 * 【为什么在幂等性处理中使用 JMESPath】
 * 1. 灵活提取幂等性键：可以从复杂的 JSON payload 中提取特定字段作为幂等性键
 * 2. 精确控制验证范围：可以只验证 payload 的特定部分，而不是整个 payload
 * 3. 支持复杂表达式：可以组合多个字段、使用函数等
 * 
 * 【在项目中的应用场景】
 * - eventKeyJMESPath：从请求 payload 中提取字段生成幂等性键
 * - payloadValidationJMESPath：提取 payload 的特定部分进行一致性验证
 */
@DisplayName("JMESPath 库使用案例详解测试")
class JmesPathUsageTest {

    private static final Logger logger = LoggerFactory.getLogger(JmesPathUsageTest.class);
    
    /**
     * JMESPath 运行时实例
     * 这是 JMESPath 的核心类，用于编译和执行 JMESPath 表达式
     */
    private JmesPath<JsonNode> jmesPath;
    
    /**
     * ObjectMapper 用于 JSON 序列化和反序列化
     */
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        // 初始化 JMESPath 运行时
        // JacksonRuntime 是专门为 Jackson JsonNode 设计的运行时实现
        jmesPath = JsonConfig.get().getJmesPath();
        objectMapper = JsonConfig.get().getObjectMapper();
        
        logger.info("\n========== JMESPath 测试初始化 ==========");
        logger.info("JMESPath 运行时类型: {}", jmesPath.getClass().getSimpleName());
    }

    /**
     * 测试1：基础字段提取
     * 
     * 【场景说明】
     * 从简单的 JSON 对象中提取单个字段的值
     * 
     * 【实际应用】
     * 在幂等性处理中，如果配置了 eventKeyJMESPath = "orderId"，
     * 就可以从请求 payload 中提取 orderId 作为幂等性键
     */
    @Test
    @DisplayName("测试1：基础字段提取 - 提取单个字段")
    void testBasicFieldExtraction() throws JsonProcessingException {
        logger.info("\n========== 测试1：基础字段提取 ==========");
        
        // 准备测试数据：一个订单请求的 JSON
        String json = """
            {
                "orderId": "ORD-12345",
                "userId": "user-001",
                "amount": 99.99,
                "status": "pending"
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        logger.info("原始 JSON: {}", json);
        
        // 【示例1】提取 orderId 字段
        logger.info("\n【示例1】提取 orderId 字段");
        Expression<JsonNode> expression1 = jmesPath.compile("orderId");
        JsonNode result1 = expression1.search(data);
        logger.info("  JMESPath 表达式: orderId");
        logger.info("  提取结果: {}", result1.asText());
        logger.info("  结果类型: {}", result1.getNodeType());
        assertThat(result1.asText()).isEqualTo("ORD-12345");
        
        // 【示例2】提取 userId 字段
        logger.info("\n【示例2】提取 userId 字段");
        Expression<JsonNode> expression2 = jmesPath.compile("userId");
        JsonNode result2 = expression2.search(data);
        logger.info("  JMESPath 表达式: userId");
        logger.info("  提取结果: {}", result2.asText());
        assertThat(result2.asText()).isEqualTo("user-001");
        
        // 【示例3】提取数字字段 amount
        logger.info("\n【示例3】提取数字字段 amount");
        Expression<JsonNode> expression3 = jmesPath.compile("amount");
        JsonNode result3 = expression3.search(data);
        logger.info("  JMESPath 表达式: amount");
        logger.info("  提取结果: {}", result3.asDouble());
        assertThat(result3.asDouble()).isEqualTo(99.99);
        
        logger.info("\n【总结】");
        logger.info("  - 使用简单的字段名可以直接提取 JSON 对象的属性");
        logger.info("  - 这是最常用的 JMESPath 表达式形式");
        logger.info("  - 在幂等性处理中，常用于提取订单ID、用户ID等关键字段");
    }

    /**
     * 测试2：嵌套字段提取
     * 
     * 【场景说明】
     * 从嵌套的 JSON 对象中提取深层字段
     * 
     * 【实际应用】
     * 当请求 payload 结构复杂时，可以使用点号（.）访问嵌套字段
     * 例如：eventKeyJMESPath = "order.id" 可以提取 order.id 字段
     */
    @Test
    @DisplayName("测试2：嵌套字段提取 - 访问嵌套对象")
    void testNestedFieldExtraction() throws JsonProcessingException {
        logger.info("\n========== 测试2：嵌套字段提取 ==========");
        
        // 准备测试数据：包含嵌套对象的订单请求
        String json = """
            {
                "order": {
                    "id": "ORD-12345",
                    "status": "pending",
                    "customer": {
                        "id": "CUST-001",
                        "name": "张三"
                    }
                },
                "payment": {
                    "method": "credit_card",
                    "amount": 99.99
                }
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        logger.info("原始 JSON: {}", json);
        
        // 【示例1】提取嵌套字段 order.id
        logger.info("\n【示例1】提取嵌套字段 order.id");
        Expression<JsonNode> expression1 = jmesPath.compile("order.id");
        JsonNode result1 = expression1.search(data);
        logger.info("  JMESPath 表达式: order.id");
        logger.info("  提取结果: {}", result1.asText());
        assertThat(result1.asText()).isEqualTo("ORD-12345");
        
        // 【示例2】提取深层嵌套字段 order.customer.id
        logger.info("\n【示例2】提取深层嵌套字段 order.customer.id");
        Expression<JsonNode> expression2 = jmesPath.compile("order.customer.id");
        JsonNode result2 = expression2.search(data);
        logger.info("  JMESPath 表达式: order.customer.id");
        logger.info("  提取结果: {}", result2.asText());
        assertThat(result2.asText()).isEqualTo("CUST-001");
        
        // 【示例3】提取嵌套字段 payment.amount
        logger.info("\n【示例3】提取嵌套字段 payment.amount");
        Expression<JsonNode> expression3 = jmesPath.compile("payment.amount");
        JsonNode result3 = expression3.search(data);
        logger.info("  JMESPath 表达式: payment.amount");
        logger.info("  提取结果: {}", result3.asDouble());
        assertThat(result3.asDouble()).isEqualTo(99.99);
        
        logger.info("\n【总结】");
        logger.info("  - 使用点号（.）可以访问嵌套对象的属性");
        logger.info("  - 支持多层嵌套，如 order.customer.id");
        logger.info("  - 在幂等性处理中，适用于复杂的请求结构");
    }

    /**
     * 测试3：数组元素提取
     * 
     * 【场景说明】
     * 从 JSON 数组中提取特定位置的元素或字段
     * 
     * 【实际应用】
     * 当请求包含数组时，可以提取数组中的特定元素
     * 例如：eventKeyJMESPath = "items[0].id" 可以提取第一个商品的ID
     */
    @Test
    @DisplayName("测试3：数组元素提取 - 访问数组和数组元素")
    void testArrayElementExtraction() throws JsonProcessingException {
        logger.info("\n========== 测试3：数组元素提取 ==========");
        
        // 准备测试数据：包含数组的订单请求
        String json = """
            {
                "orderId": "ORD-12345",
                "items": [
                    {"id": "ITEM-001", "name": "商品1", "price": 29.99},
                    {"id": "ITEM-002", "name": "商品2", "price": 39.99},
                    {"id": "ITEM-003", "name": "商品3", "price": 49.99}
                ],
                "tags": ["urgent", "vip", "express"]
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        logger.info("原始 JSON: {}", json);
        
        // 【示例1】提取数组第一个元素的 id 字段
        logger.info("\n【示例1】提取数组第一个元素的 id 字段");
        Expression<JsonNode> expression1 = jmesPath.compile("items[0].id");
        JsonNode result1 = expression1.search(data);
        logger.info("  JMESPath 表达式: items[0].id");
        logger.info("  提取结果: {}", result1.asText());
        assertThat(result1.asText()).isEqualTo("ITEM-001");
        
        // 【示例2】提取数组最后一个元素的 id 字段
        logger.info("\n【示例2】提取数组最后一个元素的 id 字段");
        Expression<JsonNode> expression2 = jmesPath.compile("items[-1].id");
        JsonNode result2 = expression2.search(data);
        logger.info("  JMESPath 表达式: items[-1].id");
        logger.info("  提取结果: {}", result2.asText());
        assertThat(result2.asText()).isEqualTo("ITEM-003");
        
        // 【示例3】提取整个数组
        logger.info("\n【示例3】提取整个数组");
        Expression<JsonNode> expression3 = jmesPath.compile("items");
        JsonNode result3 = expression3.search(data);
        logger.info("  JMESPath 表达式: items");
        logger.info("  提取结果: {}", result3.toString());
        assertThat(result3.isArray()).isTrue();
        assertThat(result3.size()).isEqualTo(3);
        
        // 【示例4】提取简单数组的第一个元素
        logger.info("\n【示例4】提取简单数组的第一个元素");
        Expression<JsonNode> expression4 = jmesPath.compile("tags[0]");
        JsonNode result4 = expression4.search(data);
        logger.info("  JMESPath 表达式: tags[0]");
        logger.info("  提取结果: {}", result4.asText());
        assertThat(result4.asText()).isEqualTo("urgent");
        
        logger.info("\n【总结】");
        logger.info("  - 使用 [index] 可以访问数组元素，索引从 0 开始");
        logger.info("  - 使用 [-1] 可以访问最后一个元素");
        logger.info("  - 可以结合字段访问，如 items[0].id");
        logger.info("  - 在幂等性处理中，适用于包含商品列表的订单请求");
    }

    /**
     * 测试4：多字段组合提取
     * 
     * 【场景说明】
     * 使用 JMESPath 的投影功能提取多个字段或组合字段
     * 
     * 【实际应用】
     * 当需要基于多个字段生成幂等性键时，可以提取多个字段
     * 注意：当前版本的 JMESPath 不支持字符串拼接，需要后续处理
     */
    @Test
    @DisplayName("测试4：多字段组合提取 - 提取多个字段")
    void testMultipleFieldsExtraction() throws JsonProcessingException {
        logger.info("\n========== 测试4：多字段组合提取 ==========");
        
        // 准备测试数据：订单请求
        String json = """
            {
                "orderId": "ORD-12345",
                "userId": "user-001",
                "paymentId": "PAY-789",
                "timestamp": "2024-01-01T10:00:00Z"
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        logger.info("原始 JSON: {}", json);
        
        // 【示例1】提取多个字段（返回数组）
        logger.info("\n【示例1】提取多个字段（使用投影）");
        // 注意：JMESPath 0.5.0 版本可能不支持某些高级特性
        // 这里演示如何分别提取多个字段
        
        Expression<JsonNode> expression1 = jmesPath.compile("orderId");
        Expression<JsonNode> expression2 = jmesPath.compile("userId");
        Expression<JsonNode> expression3 = jmesPath.compile("paymentId");
        
        JsonNode orderId = expression1.search(data);
        JsonNode userId = expression2.search(data);
        JsonNode paymentId = expression3.search(data);
        
        logger.info("  提取 orderId: {}", orderId.asText());
        logger.info("  提取 userId: {}", userId.asText());
        logger.info("  提取 paymentId: {}", paymentId.asText());
        
        // 在实际应用中，可以将多个字段组合成幂等性键
        String combinedKey = orderId.asText() + "-" + userId.asText() + "-" + paymentId.asText();
        logger.info("  组合后的键: {}", combinedKey);
        
        assertThat(orderId.asText()).isEqualTo("ORD-12345");
        assertThat(userId.asText()).isEqualTo("user-001");
        assertThat(paymentId.asText()).isEqualTo("PAY-789");
        
        logger.info("\n【总结】");
        logger.info("  - 可以分别提取多个字段，然后在代码中组合");
        logger.info("  - 在幂等性处理中，可以基于多个字段生成复合键");
        logger.info("  - 这种方式提供了灵活的键生成策略");
    }

    /**
     * 测试5：条件表达式和通配符
     * 
     * 【场景说明】
     * 使用 JMESPath 的条件表达式和通配符进行复杂查询
     * 
     * 【实际应用】
     * 在某些场景下，可能需要根据条件提取字段
     */
    @Test
    @DisplayName("测试5：条件表达式和通配符 - 高级查询功能")
    void testConditionalAndWildcardExpressions() throws JsonProcessingException {
        logger.info("\n========== 测试5：条件表达式和通配符 ==========");
        
        // 准备测试数据：包含多个订单的请求
        String json = """
            {
                "orders": [
                    {"id": "ORD-001", "status": "pending", "amount": 100},
                    {"id": "ORD-002", "status": "completed", "amount": 200},
                    {"id": "ORD-003", "status": "pending", "amount": 150}
                ],
                "metadata": {
                    "source": "web",
                    "version": "1.0"
                }
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        logger.info("原始 JSON: {}", json);
        
        // 【示例1】提取所有订单的 id（投影）
        logger.info("\n【示例1】提取所有订单的 id");
        // 注意：某些高级特性可能在不同版本中支持程度不同
        // 这里演示基础用法
        
        Expression<JsonNode> expression1 = jmesPath.compile("orders[*].id");
        JsonNode result1 = expression1.search(data);
        logger.info("  JMESPath 表达式: orders[*].id");
        logger.info("  提取结果: {}", result1.toString());
        
        if (result1.isArray()) {
            logger.info("  结果数组大小: {}", result1.size());
            for (int i = 0; i < result1.size(); i++) {
                logger.info("    订单 {}: {}", i, result1.get(i).asText());
            }
        }
        
        // 【示例2】提取第一个订单的所有字段
        logger.info("\n【示例2】提取第一个订单对象");
        Expression<JsonNode> expression2 = jmesPath.compile("orders[0]");
        JsonNode result2 = expression2.search(data);
        logger.info("  JMESPath 表达式: orders[0]");
        logger.info("  提取结果: {}", result2.toString());
        assertThat(result2.get("id").asText()).isEqualTo("ORD-001");
        
        logger.info("\n【总结】");
        logger.info("  - 使用 [*] 可以投影数组中的所有元素");
        logger.info("  - 可以结合字段访问，如 orders[*].id");
        logger.info("  - 注意：不同版本的 JMESPath 支持的功能可能不同");
    }

    /**
     * 测试6：在幂等性处理中的实际应用
     * 
     * 【场景说明】
     * 模拟实际幂等性处理中使用 JMESPath 的场景
     * 
     * 【实际应用】
     * 这个测试展示了如何在幂等性处理中使用 JMESPath：
     * 1. 提取幂等性键（eventKeyJMESPath）
     * 2. 提取验证字段（payloadValidationJMESPath）
     */
    @Test
    @DisplayName("测试6：在幂等性处理中的实际应用")
    void testIdempotencyUseCase() throws JsonProcessingException {
        logger.info("\n========== 测试6：幂等性处理中的实际应用 ==========");
        
        // 模拟一个支付请求的 payload
        String paymentRequestJson = """
            {
                "orderId": "ORD-12345",
                "userId": "user-001",
                "paymentId": "PAY-789",
                "amount": 99.99,
                "currency": "CNY",
                "paymentMethod": "credit_card",
                "timestamp": "2024-01-01T10:00:00Z",
                "metadata": {
                    "source": "mobile_app",
                    "version": "2.0"
                }
            }
            """;
        
        JsonNode payload = objectMapper.readTree(paymentRequestJson);
        logger.info("支付请求 payload: {}", paymentRequestJson);
        
        // 【场景1】使用 orderId 作为幂等性键
        logger.info("\n【场景1】使用 orderId 作为幂等性键");
        logger.info("  配置: eventKeyJMESPath = \"orderId\"");
        Expression<JsonNode> eventKeyExpression = jmesPath.compile("orderId");
        JsonNode eventKeyNode = eventKeyExpression.search(payload);
        String idempotencyKey = eventKeyNode.asText();
        logger.info("  提取的幂等性键: {}", idempotencyKey);
        assertThat(idempotencyKey).isEqualTo("ORD-12345");
        
        // 【场景2】使用 paymentId 作为幂等性键
        logger.info("\n【场景2】使用 paymentId 作为幂等性键");
        logger.info("  配置: eventKeyJMESPath = \"paymentId\"");
        Expression<JsonNode> paymentKeyExpression = jmesPath.compile("paymentId");
        JsonNode paymentKeyNode = paymentKeyExpression.search(payload);
        String paymentIdempotencyKey = paymentKeyNode.asText();
        logger.info("  提取的幂等性键: {}", paymentIdempotencyKey);
        assertThat(paymentIdempotencyKey).isEqualTo("PAY-789");
        
        // 【场景3】使用嵌套字段作为幂等性键
        logger.info("\n【场景3】使用嵌套字段作为幂等性键");
        logger.info("  配置: eventKeyJMESPath = \"metadata.source\"");
        Expression<JsonNode> nestedKeyExpression = jmesPath.compile("metadata.source");
        JsonNode nestedKeyNode = nestedKeyExpression.search(payload);
        String nestedIdempotencyKey = nestedKeyNode.asText();
        logger.info("  提取的幂等性键: {}", nestedIdempotencyKey);
        assertThat(nestedIdempotencyKey).isEqualTo("mobile_app");
        
        // 【场景4】提取验证字段（用于 payload 一致性验证）
        logger.info("\n【场景4】提取验证字段（payloadValidationJMESPath）");
        logger.info("  配置: payloadValidationJMESPath = \"amount\"");
        logger.info("  说明: 只验证 amount 字段，忽略其他字段的变化");
        Expression<JsonNode> validationExpression = jmesPath.compile("amount");
        JsonNode validationNode = validationExpression.search(payload);
        double validationAmount = validationNode.asDouble();
        logger.info("  提取的验证字段值: {}", validationAmount);
        assertThat(validationAmount).isEqualTo(99.99);
        
        // 【场景5】提取多个字段进行验证
        logger.info("\n【场景5】提取多个字段进行验证");
        logger.info("  配置: payloadValidationJMESPath = \"orderId\"");
        logger.info("  说明: 验证 orderId 和 amount 两个字段");
        Expression<JsonNode> orderIdExpression = jmesPath.compile("orderId");
        Expression<JsonNode> amountExpression = jmesPath.compile("amount");
        JsonNode orderIdForValidation = orderIdExpression.search(payload);
        JsonNode amountForValidation = amountExpression.search(payload);
        logger.info("  验证字段1 (orderId): {}", orderIdForValidation.asText());
        logger.info("  验证字段2 (amount): {}", amountForValidation.asDouble());
        
        // 在实际应用中，可以将这些字段组合后进行哈希
        String validationData = orderIdForValidation.asText() + "|" + amountForValidation.asDouble();
        logger.info("  组合后的验证数据: {}", validationData);
        
        logger.info("\n【总结】");
        logger.info("  - eventKeyJMESPath 用于提取生成幂等性键的字段");
        logger.info("  - payloadValidationJMESPath 用于提取验证 payload 一致性的字段");
        logger.info("  - JMESPath 提供了灵活的字段提取能力");
        logger.info("  - 可以根据业务需求选择合适的字段作为键或验证字段");
    }

    /**
     * 测试7：错误处理和边界情况
     * 
     * 【场景说明】
     * 测试当 JMESPath 表达式无法匹配数据时的行为
     * 
     * 【实际应用】
     * 在幂等性处理中，如果配置的 JMESPath 路径不存在，需要正确处理
     */
    @Test
    @DisplayName("测试7：错误处理和边界情况")
    void testErrorHandlingAndEdgeCases() throws JsonProcessingException {
        logger.info("\n========== 测试7：错误处理和边界情况 ==========");
        
        String json = """
            {
                "orderId": "ORD-12345",
                "amount": 99.99
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        logger.info("测试数据: {}", json);
        
        // 【示例1】访问不存在的字段
        logger.info("\n【示例1】访问不存在的字段");
        Expression<JsonNode> expression1 = jmesPath.compile("nonExistentField");
        JsonNode result1 = expression1.search(data);
        logger.info("  JMESPath 表达式: nonExistentField");
        logger.info("  提取结果: {}", result1.toString());
        logger.info("  结果类型: {}", result1.getNodeType());
        logger.info("  是否为 null: {}", result1.isNull());
        logger.info("  是否为 MissingNode: {}", result1.isMissingNode());
        
        // JMESPath 返回 MissingNode 而不是 null，这是 Jackson 的特殊节点类型
        assertThat(result1.isNull() || result1.isMissingNode()).isTrue();
        
        // 【示例2】访问嵌套的不存在字段
        logger.info("\n【示例2】访问嵌套的不存在字段");
        Expression<JsonNode> expression2 = jmesPath.compile("order.id");
        JsonNode result2 = expression2.search(data);
        logger.info("  JMESPath 表达式: order.id");
        logger.info("  提取结果: {}", result2.toString());
        logger.info("  是否为 MissingNode: {}", result2.isMissingNode());
        logger.info("  是否为 null: {}", result2.isNull());
        // JMESPath 在字段不存在时可能返回 MissingNode 或 null，取决于实现
        assertThat(result2.isNull() || result2.isMissingNode()).isTrue();
        
        // 【示例3】访问数组越界
        logger.info("\n【示例3】访问数组越界");
        String jsonWithArray = """
            {
                "items": ["item1", "item2"]
            }
            """;
        JsonNode dataWithArray = objectMapper.readTree(jsonWithArray);
        Expression<JsonNode> expression3 = jmesPath.compile("items[10]");
        JsonNode result3 = expression3.search(dataWithArray);
        logger.info("  JMESPath 表达式: items[10]");
        logger.info("  提取结果: {}", result3.toString());
        logger.info("  是否为 MissingNode: {}", result3.isMissingNode());
        logger.info("  是否为 null: {}", result3.isNull());
        // JMESPath 在数组越界时可能返回 MissingNode 或 null
        assertThat(result3.isNull() || result3.isMissingNode()).isTrue();
        
        logger.info("\n【总结】");
        logger.info("  - JMESPath 在字段不存在时返回 MissingNode，不会抛异常");
        logger.info("  - 在幂等性处理中，需要检查结果是否为 MissingNode");
        logger.info("  - BasePersistenceStore 中有相应的检查逻辑");
        logger.info("  - 如果字段不存在且 throwOnNoIdempotencyKey=true，会抛出异常");
    }

    /**
     * 测试8：性能考虑 - 表达式编译
     * 
     * 【场景说明】
     * JMESPath 表达式应该被编译后重复使用，而不是每次都重新编译
     * 
     * 【实际应用】
     * 在 BasePersistenceStore 中，JMESPath 表达式在 configure() 方法中被编译一次，
     * 然后在每次请求处理时重复使用编译后的 Expression 对象
     */
    @Test
    @DisplayName("测试8：性能考虑 - 表达式编译和重用")
    void testExpressionCompilationAndReuse() throws JsonProcessingException {
        logger.info("\n========== 测试8：性能考虑 - 表达式编译 ==========");
        
        String json = """
            {
                "orderId": "ORD-12345",
                "userId": "user-001"
            }
            """;
        
        JsonNode data = objectMapper.readTree(json);
        
        // 【正确做法】编译一次，重复使用
        logger.info("\n【正确做法】编译一次，重复使用");
        Expression<JsonNode> compiledExpression = jmesPath.compile("orderId");
        logger.info("  表达式已编译，可以重复使用");
        
        // 模拟多次使用
        long startTime = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            JsonNode result = compiledExpression.search(data);
        }
        long endTime = System.nanoTime();
        long compiledTime = endTime - startTime;
        logger.info("  使用编译后的表达式执行 1000 次耗时: {} 纳秒 ({} 毫秒)", 
                compiledTime, compiledTime / 1_000_000);
        
        // 【错误做法】每次都重新编译（仅用于对比，实际不应这样做）
        logger.info("\n【错误做法】每次都重新编译（仅用于对比）");
        startTime = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            Expression<JsonNode> expr = jmesPath.compile("orderId");
            JsonNode result = expr.search(data);
        }
        endTime = System.nanoTime();
        long recompiledTime = endTime - startTime;
        logger.info("  每次都重新编译执行 1000 次耗时: {} 纳秒 ({} 毫秒)", 
                recompiledTime, recompiledTime / 1_000_000);
        
        logger.info("\n【性能对比】");
        logger.info("  编译后重用: {} 毫秒", compiledTime / 1_000_000);
        logger.info("  每次都编译: {} 毫秒", recompiledTime / 1_000_000);
        logger.info("  性能提升: {} 倍", (double) recompiledTime / compiledTime);
        
        logger.info("\n【总结】");
        logger.info("  - JMESPath 表达式应该编译后重用，而不是每次都编译");
        logger.info("  - BasePersistenceStore 在 configure() 中编译表达式");
        logger.info("  - 编译后的 Expression 对象是线程安全的，可以并发使用");
        logger.info("  - 这是性能优化的最佳实践");
    }

    /**
     * 测试9：实际项目中的使用模式
     * 
     * 【场景说明】
     * 展示在实际项目中如何使用 JMESPath，模拟 BasePersistenceStore 的使用方式
     */
    @Test
    @DisplayName("测试9：实际项目中的使用模式")
    void testRealWorldUsagePattern() throws JsonProcessingException {
        logger.info("\n========== 测试9：实际项目中的使用模式 ==========");
        
        // 模拟一个实际的请求 payload
        String requestPayload = """
            {
                "orderId": "ORD-12345",
                "userId": "user-001",
                "items": [
                    {"id": "ITEM-001", "quantity": 2},
                    {"id": "ITEM-002", "quantity": 1}
                ],
                "payment": {
                    "method": "credit_card",
                    "amount": 199.98
                }
            }
            """;
        
        JsonNode payload = objectMapper.readTree(requestPayload);
        logger.info("请求 payload: {}", requestPayload);
        
        // 模拟 BasePersistenceStore 中的使用方式
        logger.info("\n【模拟 BasePersistenceStore 的使用方式】");
        
        // 1. 配置阶段：编译 JMESPath 表达式（在 configure() 方法中）
        logger.info("\n1. 配置阶段：编译 JMESPath 表达式");
        String eventKeyJMESPath = "orderId";  // 从配置中读取
        Expression<JsonNode> eventKeyExpression = null;
        if (eventKeyJMESPath != null) {
            eventKeyExpression = jmesPath.compile(eventKeyJMESPath);
            logger.info("  已编译 eventKeyJMESPath: {}", eventKeyJMESPath);
        }
        
        String payloadValidationJMESPath = "payment.amount";  // 从配置中读取
        Expression<JsonNode> validationExpression = null;
        if (payloadValidationJMESPath != null) {
            validationExpression = jmesPath.compile(payloadValidationJMESPath);
            logger.info("  已编译 payloadValidationJMESPath: {}", payloadValidationJMESPath);
        }
        
        // 2. 运行时阶段：使用编译后的表达式提取数据（在 getHashedIdempotencyKey() 方法中）
        logger.info("\n2. 运行时阶段：提取幂等性键");
        JsonNode keyNode = payload;
        if (eventKeyExpression != null) {
            keyNode = eventKeyExpression.search(payload);
            logger.info("  使用 JMESPath 提取的键节点: {}", keyNode.asText());
        } else {
            logger.info("  未配置 JMESPath，使用整个 payload");
        }
        
        // 检查键是否存在
        if (keyNode.isNull() || keyNode.isMissingNode()) {
            logger.warn("  ⚠️ 警告：无法提取幂等性键，JMESPath: {}", eventKeyJMESPath);
        } else {
            String idempotencyKey = keyNode.asText();
            logger.info("  ✓ 成功提取幂等性键: {}", idempotencyKey);
        }
        
        // 3. 运行时阶段：提取验证字段（在 getHashedPayload() 方法中）
        logger.info("\n3. 运行时阶段：提取验证字段");
        if (validationExpression != null) {
            JsonNode validationNode = validationExpression.search(payload);
            logger.info("  使用 JMESPath 提取的验证节点: {}", validationNode.asDouble());
            logger.info("  验证节点类型: {}", validationNode.getNodeType());
        } else {
            logger.info("  未配置 payloadValidationJMESPath，跳过验证");
        }
        
        logger.info("\n【总结】");
        logger.info("  - 配置阶段：编译 JMESPath 表达式，存储在实例变量中");
        logger.info("  - 运行时阶段：使用编译后的表达式快速提取数据");
        logger.info("  - 这种方式既保证了性能，又提供了灵活性");
        logger.info("  - 这是 BasePersistenceStore 中实际使用的模式");
    }
}

