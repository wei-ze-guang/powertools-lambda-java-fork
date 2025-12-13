package com.wzg.idempotency.json;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.wzg.idempotency.core.JsonConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TypeReference 和 JsonNode 详解测试
 * 
 * 本测试类详细说明了：
 * 1. 什么是 TypeReference，为什么需要它
 * 2. 什么是 JsonNode，为什么需要它
 * 3. 它们的使用场景和最佳实践
 * 
 * 【核心概念】
 * 
 * TypeReference:
 * - Jackson 库中用于处理泛型类型的类
 * - 解决 Java 类型擦除（Type Erasure）问题
 * - 在运行时保留泛型类型信息，使得 Jackson 能够正确反序列化泛型对象
 * 
 * JsonNode:
 * - Jackson 库中表示 JSON 树结构的抽象类
 * - 提供动态访问和操作 JSON 数据的能力
 * - 不需要预先定义 Java 类，可以灵活处理任意 JSON 结构
 */
@DisplayName("TypeReference 和 JsonNode 详解测试")
class TypeReferenceAndJsonNodeTest {

    private static final Logger logger = LoggerFactory.getLogger(TypeReferenceAndJsonNodeTest.class);
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = JsonConfig.get().getObjectMapper();
    }

    // ========== TypeReference 详解 ==========

    /**
     * 测试1：为什么需要 TypeReference - Java 类型擦除问题演示
     * 
     * 【问题背景】
     * Java 的泛型在编译后会被擦除（Type Erasure），运行时无法获取泛型的具体类型信息。
     * 例如：List<String> 在运行时只是 List，无法知道是 List<String> 还是 List<Integer>
     * 
     * 【场景】
     * 当我们需要反序列化 JSON 到泛型类型时（如 Map<String, List<Product>>），
     * Jackson 需要知道确切的泛型类型才能正确反序列化。
     * 
     * 【解决方案】
     * TypeReference 通过匿名内部类的方式，在运行时保留泛型类型信息。
     */
    @Test
    @DisplayName("测试1：为什么需要 TypeReference - 类型擦除问题演示")
    void testWhyNeedTypeReference_TypeErasureProblem() throws JsonProcessingException {
        logger.info("\n========== 测试1：TypeReference 的必要性 ==========");
        
        String json = "{\"name\":\"张三\",\"age\":25,\"tags\":[\"java\",\"spring\"]}";
        
        // 【错误示例】直接使用 Class，无法处理泛型
        logger.info("\n【错误示例】使用 Class 反序列化到 Map<String, Object>");
        try {
            // 编译错误：Map.class 无法表示 Map<String, Object>
            // Map<String, Object> map = objectMapper.readValue(json, Map.class);
            logger.warn("  ❌ 无法使用 Map.class，因为类型擦除，无法指定泛型类型");
        } catch (Exception e) {
            logger.error("  错误: {}", e.getMessage());
        }
        
        // 【正确示例1】使用 TypeReference 处理简单泛型
        logger.info("\n【正确示例1】使用 TypeReference 反序列化到 Map<String, Object>");
        try {
            Map<String, Object> map1 = objectMapper.readValue(
                    json, 
                    new TypeReference<Map<String, Object>>() {}
            );
            logger.info("  ✅ 成功反序列化: {}", map1);
            assertThat(map1).containsKey("name");
            assertThat(map1.get("name")).isEqualTo("张三");
        } catch (Exception e) {
            logger.error("  错误: {}", e.getMessage());
            throw e;
        }
        
        // 【正确示例2】使用 TypeReference 处理嵌套泛型
        logger.info("\n【正确示例2】使用 TypeReference 反序列化到 Map<String, List<String>>");
        String jsonWithList = "{\"items\":[\"item1\",\"item2\"],\"tags\":[\"tag1\",\"tag2\"]}";
        try {
            Map<String, List<String>> map2 = objectMapper.readValue(
                    jsonWithList,
                    new TypeReference<Map<String, List<String>>>() {}
            );
            logger.info("  ✅ 成功反序列化嵌套泛型: {}", map2);
            assertThat(map2.get("items")).hasSize(2);
            assertThat(map2.get("items").get(0)).isEqualTo("item1");
        } catch (Exception e) {
            logger.error("  错误: {}", e.getMessage());
            throw e;
        }
        
        logger.info("\n【总结】");
        logger.info("  - Java 类型擦除导致运行时无法获取泛型类型信息");
        logger.info("  - TypeReference 通过匿名内部类在运行时保留泛型类型");
        logger.info("  - 这是 Jackson 反序列化泛型类型的标准方式");
    }

    /**
     * 测试2：TypeReference 的使用场景 - 复杂泛型类型
     * 
     * 【适用场景】
     * 1. 反序列化包含泛型的复杂数据结构
     * 2. 处理 Map、List、Set 等集合类型
     * 3. 处理嵌套的泛型结构（如 Map<String, List<Map<String, Object>>>）
     * 4. 在幂等性处理中，当返回值是泛型类型时
     */
    @Test
    @DisplayName("测试2：TypeReference 的使用场景 - 复杂泛型类型")
    void testTypeReferenceUsage_ComplexGenericTypes() throws JsonProcessingException {
        logger.info("\n========== 测试2：TypeReference 使用场景 ==========");
        
        // 场景1：Map<String, List<Product>>
        logger.info("\n【场景1】Map<String, List<Product>> - 商品分类");
        String productsJson = "{\"electronics\":[{\"id\":1,\"name\":\"手机\"},{\"id\":2,\"name\":\"电脑\"}]," +
                "\"books\":[{\"id\":3,\"name\":\"Java编程\"}]}";
        
        Map<String, List<Product>> productsByCategory = objectMapper.readValue(
                productsJson,
                new TypeReference<Map<String, List<Product>>>() {}
        );
        logger.info("  ✅ 商品分类: {}", productsByCategory);
        assertThat(productsByCategory.get("electronics")).hasSize(2);
        
        // 场景2：List<Map<String, Object>>
        logger.info("\n【场景2】List<Map<String, Object>> - 动态数据列表");
        String dynamicListJson = "[{\"key1\":\"value1\",\"key2\":100},{\"key3\":\"value3\",\"key4\":200}]";
        
        List<Map<String, Object>> dynamicList = objectMapper.readValue(
                dynamicListJson,
                new TypeReference<List<Map<String, Object>>>() {}
        );
        logger.info("  ✅ 动态列表: {}", dynamicList);
        assertThat(dynamicList).hasSize(2);
        
        // 场景3：Map<String, Map<String, Integer>>
        logger.info("\n【场景3】Map<String, Map<String, Integer>> - 嵌套 Map");
        String nestedMapJson = "{\"user1\":{\"age\":25,\"score\":100},\"user2\":{\"age\":30,\"score\":200}}";
        
        Map<String, Map<String, Integer>> nestedMap = objectMapper.readValue(
                nestedMapJson,
                new TypeReference<Map<String, Map<String, Integer>>>() {}
        );
        logger.info("  ✅ 嵌套 Map: {}", nestedMap);
        assertThat(nestedMap.get("user1").get("age")).isEqualTo(25);
        
        logger.info("\n【TypeReference 最佳使用场景】");
        logger.info("  1. ✅ 反序列化泛型集合类型（List、Map、Set）");
        logger.info("  2. ✅ 处理嵌套的泛型结构");
        logger.info("  3. ✅ 在幂等性处理中，当返回值是泛型类型时");
        logger.info("  4. ✅ 处理动态数据结构，无法预先定义具体类型时");
        logger.info("  5. ❌ 不适用于简单类型（String、Integer 等），使用 Class 即可");
    }

    /**
     * 测试3：TypeReference 在幂等性处理中的应用
     * 
     * 【实际应用】
     * 在幂等性处理中，当方法的返回值是泛型类型时，需要使用 TypeReference
     * 来确保缓存的结果能够正确反序列化。
     */
    @Test
    @DisplayName("测试3：TypeReference 在幂等性处理中的应用")
    void testTypeReferenceInIdempotency() throws JsonProcessingException {
        logger.info("\n========== 测试3：TypeReference 在幂等性中的应用 ==========");
        
        logger.info("\n【场景】方法返回 Map<String, List<String>>");
        logger.info("  当使用幂等性功能时，返回值会被序列化为 JSON 存储");
        logger.info("  再次调用时，需要从 JSON 反序列化回原始类型");
        logger.info("  如果返回值是泛型类型，必须使用 TypeReference");
        
        // 模拟幂等性处理中的序列化和反序列化
        Map<String, List<String>> originalResult = new HashMap<>();
        originalResult.put("items", Arrays.asList("item1", "item2", "item3"));
        originalResult.put("tags", Arrays.asList("tag1", "tag2"));
        
        logger.info("\n【步骤1】序列化结果到 JSON");
        String json = objectMapper.writeValueAsString(originalResult);
        logger.info("  JSON: {}", json);
        
        logger.info("\n【步骤2】从 JSON 反序列化（使用 TypeReference）");
        Map<String, List<String>> deserializedResult = objectMapper.readValue(
                json,
                new TypeReference<Map<String, List<String>>>() {}
        );
        logger.info("  反序列化结果: {}", deserializedResult);
        
        // 验证类型正确性
        assertThat(deserializedResult).isEqualTo(originalResult);
        assertThat(deserializedResult.get("items")).isInstanceOf(List.class);
        assertThat(deserializedResult.get("items").get(0)).isInstanceOf(String.class);
        
        logger.info("\n【关键点】");
        logger.info("  - 如果使用 Map.class，反序列化后的 List 可能是 List<LinkedHashMap>");
        logger.info("  - 使用 TypeReference 可以确保类型完全正确");
        logger.info("  - 这是幂等性功能中处理泛型返回值的标准方式");
    }

    // ========== JsonNode 详解 ==========

    /**
     * 测试4：为什么需要 JsonNode - 动态 JSON 处理
     * 
     * 【问题背景】
     * 有时候我们不知道 JSON 的确切结构，或者 JSON 结构是动态变化的。
     * 如果每次都定义对应的 Java 类，会非常繁琐且不灵活。
     * 
     * 【解决方案】
     * JsonNode 提供了一种树形结构来表示 JSON，可以动态访问和操作 JSON 数据，
     * 无需预先定义 Java 类。
     * 
     * 【优势】
     * 1. 灵活性：可以处理任意结构的 JSON
     * 2. 动态访问：可以动态获取字段，无需预先定义
     * 3. 类型安全：提供类型检查和转换方法
     * 4. 性能：树形结构，访问效率高
     */
    @Test
    @DisplayName("测试4：为什么需要 JsonNode - 动态 JSON 处理")
    void testWhyNeedJsonNode_DynamicJsonProcessing() throws JsonProcessingException {
        logger.info("\n========== 测试4：JsonNode 的必要性 ==========");
        
        String json = "{\"name\":\"张三\",\"age\":25,\"address\":{\"city\":\"北京\",\"street\":\"中关村\"}," +
                "\"hobbies\":[\"读书\",\"编程\",\"旅游\"],\"metadata\":{\"createdAt\":\"2024-01-01\",\"version\":1}}";
        
        logger.info("\n【场景1】使用 JsonNode 动态访问 JSON");
        JsonNode rootNode = objectMapper.readTree(json);
        
        // 动态访问字段，无需定义 Java 类
        logger.info("  姓名: {}", rootNode.get("name").asText());
        logger.info("  年龄: {}", rootNode.get("age").asInt());
        logger.info("  城市: {}", rootNode.get("address").get("city").asText());
        logger.info("  爱好数量: {}", rootNode.get("hobbies").size());
        logger.info("  版本: {}", rootNode.get("metadata").get("version").asInt());
        
        assertThat(rootNode.get("name").asText()).isEqualTo("张三");
        assertThat(rootNode.get("age").asInt()).isEqualTo(25);
        
        logger.info("\n【场景2】检查字段是否存在");
        logger.info("  是否有 'email' 字段: {}", rootNode.has("email"));
        logger.info("  是否有 'name' 字段: {}", rootNode.has("name"));
        
        // 安全访问，避免 NullPointerException
        if (rootNode.has("email")) {
            logger.info("  邮箱: {}", rootNode.get("email").asText());
        } else {
            logger.info("  邮箱字段不存在，使用默认值");
        }
        
        logger.info("\n【场景3】遍历 JSON 对象的所有字段");
        logger.info("  所有字段:");
        rootNode.fieldNames().forEachRemaining(fieldName -> {
            JsonNode fieldValue = rootNode.get(fieldName);
            logger.info("    {} = {} (类型: {})", fieldName, fieldValue, fieldValue.getNodeType());
        });
        
        logger.info("\n【总结】");
        logger.info("  - JsonNode 提供动态访问 JSON 的能力");
        logger.info("  - 无需预先定义 Java 类，适合处理动态结构");
        logger.info("  - 提供类型安全的访问方法（asText、asInt、asBoolean 等）");
    }

    /**
     * 测试5：JsonNode 的使用场景 - 灵活的数据处理
     * 
     * 【适用场景】
     * 1. 处理未知结构的 JSON（如第三方 API 响应）
     * 2. 动态提取 JSON 中的特定字段
     * 3. 条件性地访问 JSON 字段
     * 4. 在幂等性处理中，提取 payload 的特定部分
     * 5. JSON 数据验证和转换
     */
    @Test
    @DisplayName("测试5：JsonNode 的使用场景 - 灵活的数据处理")
    void testJsonNodeUsage_FlexibleDataProcessing() throws JsonProcessingException {
        logger.info("\n========== 测试5：JsonNode 使用场景 ==========");
        
        // 场景1：处理未知结构的 JSON
        logger.info("\n【场景1】处理未知结构的 JSON（第三方 API 响应）");
        String unknownStructureJson = "{\"status\":\"success\",\"data\":{\"user\":{\"id\":123,\"name\":\"李四\"}," +
                "\"orders\":[{\"id\":1,\"amount\":100},{\"id\":2,\"amount\":200}]},\"timestamp\":\"2024-01-01\"}";
        
        JsonNode response = objectMapper.readTree(unknownStructureJson);
        logger.info("  状态: {}", response.get("status").asText());
        logger.info("  用户ID: {}", response.get("data").get("user").get("id").asInt());
        logger.info("  订单数量: {}", response.get("data").get("orders").size());
        
        // 场景2：动态提取字段
        logger.info("\n【场景2】动态提取 JSON 中的特定字段");
        JsonNode userNode = response.get("data").get("user");
        Map<String, String> userInfo = new HashMap<>();
        userNode.fieldNames().forEachRemaining(fieldName -> {
            userInfo.put(fieldName, userNode.get(fieldName).asText());
        });
        logger.info("  提取的用户信息: {}", userInfo);
        
        // 场景3：条件性访问
        logger.info("\n【场景3】条件性访问 JSON 字段");
        JsonNode optionalField = response.path("optionalField"); // path() 方法返回 MissingNode，不会抛异常
        if (!optionalField.isMissingNode()) {
            logger.info("  可选字段存在: {}", optionalField.asText());
        } else {
            logger.info("  可选字段不存在，使用 path() 方法安全访问");
        }
        
        // 场景4：在幂等性处理中提取 payload
        logger.info("\n【场景4】在幂等性处理中提取 payload 的特定部分");
        PaymentRequest paymentRequest = new PaymentRequest();
        paymentRequest.setUserId("user123");
        paymentRequest.setOrderId("order456");
        paymentRequest.setAmount(100.0);
        paymentRequest.setPaymentId("pay789");
        
        JsonNode payload = objectMapper.valueToTree(paymentRequest);
        logger.info("  完整 payload: {}", payload);
        
        // 提取特定字段用于幂等性键
        String idempotencyKey = payload.get("paymentId").asText();
        logger.info("  提取的幂等性键: {}", idempotencyKey);
        
        // 场景5：JSON 数据转换
        logger.info("\n【场景5】JSON 数据转换和修改");
        ObjectNode mutableNode = payload.deepCopy(); // 创建可修改的副本
        mutableNode.put("status", "processed");
        mutableNode.put("processedAt", System.currentTimeMillis());
        logger.info("  修改后的 payload: {}", mutableNode);
        
        logger.info("\n【JsonNode 最佳使用场景】");
        logger.info("  1. ✅ 处理未知或动态结构的 JSON");
        logger.info("  2. ✅ 条件性访问 JSON 字段");
        logger.info("  3. ✅ 在幂等性处理中提取和操作 payload");
        logger.info("  4. ✅ JSON 数据验证和转换");
        logger.info("  5. ✅ 处理第三方 API 响应");
        logger.info("  6. ❌ 如果 JSON 结构固定且已知，建议使用具体的 Java 类");
    }

    /**
     * 测试6：JsonNode 的类型系统
     * 
     * 【JsonNode 类型】
     * JsonNode 是一个抽象类，有多种具体实现：
     * - ObjectNode: JSON 对象
     * - ArrayNode: JSON 数组
     * - TextNode: 字符串值
     * - NumericNode: 数字值（IntNode、LongNode、DoubleNode 等）
     * - BooleanNode: 布尔值
     * - NullNode: null 值
     * - MissingNode: 不存在的字段
     */
    @Test
    @DisplayName("测试6：JsonNode 的类型系统")
    void testJsonNodeTypeSystem() throws JsonProcessingException {
        logger.info("\n========== 测试6：JsonNode 类型系统 ==========");
        
        String json = "{\"string\":\"text\",\"number\":123,\"boolean\":true,\"nullValue\":null," +
                "\"array\":[1,2,3],\"object\":{\"key\":\"value\"}}";
        
        JsonNode root = objectMapper.readTree(json);
        
        logger.info("\n【类型检查】");
        logger.info("  string 字段: {} (类型: {})", root.get("string").asText(), root.get("string").getClass().getSimpleName());
        logger.info("  number 字段: {} (类型: {})", root.get("number").asInt(), root.get("number").getClass().getSimpleName());
        logger.info("  boolean 字段: {} (类型: {})", root.get("boolean").asBoolean(), root.get("boolean").getClass().getSimpleName());
        logger.info("  nullValue 字段: {} (类型: {})", root.get("nullValue"), root.get("nullValue").getClass().getSimpleName());
        logger.info("  array 字段: {} (类型: {})", root.get("array"), root.get("array").getClass().getSimpleName());
        logger.info("  object 字段: {} (类型: {})", root.get("object"), root.get("object").getClass().getSimpleName());
        
        // 类型检查方法
        logger.info("\n【类型检查方法】");
        logger.info("  isTextual(): {}", root.get("string").isTextual());
        logger.info("  isNumber(): {}", root.get("number").isNumber());
        logger.info("  isBoolean(): {}", root.get("boolean").isBoolean());
        logger.info("  isNull(): {}", root.get("nullValue").isNull());
        logger.info("  isArray(): {}", root.get("array").isArray());
        logger.info("  isObject(): {}", root.get("object").isObject());
        
        // 安全类型转换
        logger.info("\n【安全类型转换】");
        JsonNode numberNode = root.get("number");
        logger.info("  asInt(): {}", numberNode.asInt());
        logger.info("  asLong(): {}", numberNode.asLong());
        logger.info("  asDouble(): {}", numberNode.asDouble());
        logger.info("  asText(): {}", numberNode.asText()); // 数字也可以转换为文本
        
        logger.info("\n【总结】");
        logger.info("  - JsonNode 提供丰富的类型检查和转换方法");
        logger.info("  - 使用 isXxx() 方法检查类型");
        logger.info("  - 使用 asXxx() 方法安全转换类型");
        logger.info("  - MissingNode 表示字段不存在，不会抛异常");
    }

    /**
     * 测试7：JsonNode 在幂等性处理中的应用
     * 
     * 【实际应用】
     * 在幂等性处理中，payload 通常被转换为 JsonNode 格式：
     * 1. 用于提取幂等性键（通过 JMESPath）
     * 2. 用于序列化和存储
     * 3. 用于比较和验证
     */
    @Test
    @DisplayName("测试7：JsonNode 在幂等性处理中的应用")
    void testJsonNodeInIdempotency() throws JsonProcessingException {
        logger.info("\n========== 测试7：JsonNode 在幂等性中的应用 ==========");
        
        logger.info("\n【场景】幂等性处理中的 payload 转换");
        
        // 创建请求对象
        PaymentRequest request = new PaymentRequest();
        request.setUserId("user123");
        request.setOrderId("order456");
        request.setAmount(100.0);
        request.setPaymentId("pay789");
        
        logger.info("\n【步骤1】将 Java 对象转换为 JsonNode");
        JsonNode payload = objectMapper.valueToTree(request);
        logger.info("  Payload (JsonNode): {}", payload);
        logger.info("  Payload 类型: {}", payload.getClass().getSimpleName());
        
        logger.info("\n【步骤2】从 JsonNode 提取幂等性键");
        // 在实际的幂等性处理中，可能会使用 JMESPath 提取特定字段
        String idempotencyKey = payload.get("paymentId").asText();
        logger.info("  提取的幂等性键: {}", idempotencyKey);
        
        logger.info("\n【步骤3】JsonNode 序列化为 JSON 字符串（用于存储）");
        String jsonString = payload.toString();
        logger.info("  JSON 字符串: {}", jsonString);
        
        logger.info("\n【步骤4】从 JSON 字符串反序列化为 JsonNode（用于读取）");
        JsonNode deserializedPayload = objectMapper.readTree(jsonString);
        logger.info("  反序列化的 Payload: {}", deserializedPayload);
        
        // 验证一致性
        assertThat(deserializedPayload.get("paymentId").asText()).isEqualTo(payload.get("paymentId").asText());
        
        logger.info("\n【步骤5】比较两个 JsonNode（用于幂等性检查）");
        PaymentRequest request2 = new PaymentRequest();
        request2.setUserId("user123");
        request2.setOrderId("order456");
        request2.setAmount(100.0);
        request2.setPaymentId("pay789"); // 相同的 paymentId
        
        JsonNode payload2 = objectMapper.valueToTree(request2);
        boolean isEqual = payload.equals(payload2);
        logger.info("  两个 payload 是否相等: {}", isEqual);
        
        logger.info("\n【关键点】");
        logger.info("  - JsonNode 是幂等性处理中 payload 的标准格式");
        logger.info("  - 可以灵活提取和操作 payload 的任意部分");
        logger.info("  - 支持序列化和反序列化，适合存储和传输");
        logger.info("  - 提供类型安全的访问方法");
    }

    /**
     * 测试8：TypeReference vs JsonNode - 何时使用哪个
     * 
     * 【选择指南】
     * TypeReference:
     * - 适用于：已知数据结构，需要反序列化为具体的 Java 类型
     * - 优势：类型安全，IDE 支持好，代码可读性强
     * - 劣势：需要预先知道数据结构
     * 
     * JsonNode:
     * - 适用于：未知或动态数据结构，需要灵活访问
     * - 优势：灵活性高，无需定义类，适合动态场景
     * - 劣势：类型安全性较低，需要手动类型转换
     */
    @Test
    @DisplayName("测试8：TypeReference vs JsonNode - 选择指南")
    void testTypeReferenceVsJsonNode_WhenToUseWhich() throws JsonProcessingException {
        logger.info("\n========== 测试8：TypeReference vs JsonNode 选择指南 ==========");
        
        String json = "{\"name\":\"张三\",\"age\":25,\"items\":[\"item1\",\"item2\"]}";
        
        logger.info("\n【场景1】已知数据结构 - 使用 TypeReference");
        logger.info("  适用情况：");
        logger.info("    - 数据结构固定且已知");
        logger.info("    - 需要类型安全的访问");
        logger.info("    - 需要 IDE 的代码补全和类型检查");
        
        // 使用 TypeReference
        Map<String, Object> typedMap = objectMapper.readValue(
                json,
                new TypeReference<Map<String, Object>>() {}
        );
        logger.info("  结果: {}", typedMap);
        logger.info("  优势: 类型安全，IDE 支持好");
        
        logger.info("\n【场景2】未知或动态数据结构 - 使用 JsonNode");
        logger.info("  适用情况：");
        logger.info("    - 数据结构未知或动态变化");
        logger.info("    - 需要条件性访问字段");
        logger.info("    - 需要灵活操作 JSON 结构");
        
        // 使用 JsonNode
        JsonNode jsonNode = objectMapper.readTree(json);
        logger.info("  结果: {}", jsonNode);
        logger.info("  优势: 灵活性高，无需定义类");
        
        logger.info("\n【场景3】混合使用 - 最佳实践");
        logger.info("  在实际项目中，可以混合使用：");
        logger.info("    - 使用 JsonNode 提取和验证数据");
        logger.info("    - 使用 TypeReference 反序列化为具体类型");
        
        // 先使用 JsonNode 验证
        JsonNode node = objectMapper.readTree(json);
        if (node.has("name") && node.has("age")) {
            logger.info("  ✅ JSON 结构验证通过");
            
            // 再使用 TypeReference 反序列化
            Map<String, Object> result = objectMapper.readValue(
                    json,
                    new TypeReference<Map<String, Object>>() {}
            );
            logger.info("  ✅ 反序列化成功: {}", result);
        }
        
        logger.info("\n【总结 - 选择指南】");
        logger.info("  使用 TypeReference 当：");
        logger.info("    ✅ 数据结构已知且固定");
        logger.info("    ✅ 需要类型安全的访问");
        logger.info("    ✅ 返回值是泛型类型（如 Map<String, List<T>>）");
        logger.info("");
        logger.info("  使用 JsonNode 当：");
        logger.info("    ✅ 数据结构未知或动态");
        logger.info("    ✅ 需要条件性访问字段");
        logger.info("    ✅ 需要灵活操作 JSON（提取、修改、验证）");
        logger.info("    ✅ 在幂等性处理中操作 payload");
    }

    // ========== 辅助类 ==========

    /**
     * 商品类 - 用于测试
     */
    static class Product {
        private int id;
        private String name;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return "Product{id=" + id + ", name='" + name + "'}";
        }
    }

    /**
     * 支付请求类 - 用于测试
     */
    static class PaymentRequest {
        private String userId;
        private String orderId;
        private Double amount;
        private String paymentId;

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public String getOrderId() {
            return orderId;
        }

        public void setOrderId(String orderId) {
            this.orderId = orderId;
        }

        public Double getAmount() {
            return amount;
        }

        public void setAmount(Double amount) {
            this.amount = amount;
        }

        public String getPaymentId() {
            return paymentId;
        }

        public void setPaymentId(String paymentId) {
            this.paymentId = paymentId;
        }
    }
}

