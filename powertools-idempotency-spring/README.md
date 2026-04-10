# Powertools Idempotency Spring Boot 模块

## 概述

这是从 AWS Lambda Powertools Idempotency 模块重构而来的 Spring Boot 版本，完全保留了原模块的核心思想和功能，但适配了 Spring Boot 环境。

## 特性

- ✅ **完全兼容原模块思想** - 保持相同的幂等性处理逻辑
- ✅ **Spring Boot 原生支持** - 使用 Spring AOP 和自动配置
- ✅ **注解和函数式API** - 两种使用方式
- ✅ **多种存储支持** - 内存存储（默认）和 Redis 存储
- ✅ **本地缓存** - LRU 缓存提高性能
- ✅ **负载验证** - 支持 JMESPath 表达式验证
- ✅ **异常处理** - 完整的异常处理机制

## 快速开始

### 1. 添加依赖

组件本身不再传递引入 Spring Boot starter，宿主应用需要提供 AOP 能力：

```xml
<dependency>
    <groupId>com.wzg</groupId>
    <artifactId>wzg-idempotency-spring</artifactId>
    <version>1.0.0</version>
</dependency>

<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aop</artifactId>
</dependency>
```

如果使用 Redis/JDBC 存储，再由宿主应用按需增加：

```xml
<!-- Redis 存储 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis</artifactId>
</dependency>

<!-- JDBC 存储 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-jdbc</artifactId>
</dependency>
```

### 2. 配置（可选）

在 `application.yml` 中配置：

```yaml
idempotency:
  enabled: true
  store-type: memory  # memory、redis 或 jdbc
  expiration-seconds: 3600
  use-local-cache: true
  local-cache-max-items: 256
  redis:
    key-prefix: "idempotency:"
```

### 3. 使用注解方式

```java
@RestController
@RequestMapping("/api/orders")
public class OrderController {
    
    @PostMapping
    @Idempotent  // 使用注解
    public OrderResponse createOrder(@RequestBody OrderRequest request) {
        // 业务逻辑
        return orderService.create(request);
    }
    
    @PostMapping("/payment")
    @Idempotent
    public PaymentResponse pay(@RequestBody PaymentRequest request, 
                                @IdempotencyKey String paymentId) {
        // paymentId 将用作幂等性键
        return paymentService.process(request);
    }
}
```

### 4. 使用函数式API

```java
@Service
public class PaymentService {
    
    public PaymentResult processPayment(PaymentRequest request) {
        Idempotency.registerExecutionContext(springExecutionContext);
        
        return Idempotency.makeIdempotent(
            request.getPaymentId(),  // 幂等性键
            () -> executePayment(request),  // 业务逻辑
            PaymentResult.class
        );
    }
    
    private PaymentResult executePayment(PaymentRequest request) {
        // 实际的支付处理逻辑
        return new PaymentResult();
    }
}
```

## 存储选择

### 内存存储（默认）

适合开发和测试环境：

```yaml
idempotency:
  store-type: memory
```

### Redis 存储

适合生产环境，提供更好的性能和持久化：

```yaml
spring:
  data:
    redis:
      host: localhost
      port: 6379

idempotency:
  store-type: redis
  redis:
    key-prefix: "idempotency:"
```

## 配置说明

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `idempotency.enabled` | boolean | true | 是否启用幂等性 |
| `idempotency.store-type` | enum | memory | 存储类型：memory/redis/jdbc |
| `idempotency.expiration-seconds` | long | 3600 | 记录过期时间（秒） |
| `idempotency.use-local-cache` | boolean | false | 是否使用本地缓存 |
| `idempotency.local-cache-max-items` | int | 256 | 本地缓存最大条目数 |
| `idempotency.event-key-jmes-path` | string | null | 提取幂等性键的JMESPath |
| `idempotency.payload-validation-jmes-path` | string | null | 负载验证的JMESPath |
| `idempotency.throw-on-no-idempotency-key` | boolean | false | 找不到键时是否抛出异常 |
| `idempotency.redis.key-prefix` | string | idempotency: | Redis 存储键前缀 |
| `idempotency.jdbc.table-name` | string | idempotency_records | JDBC 存储表名 |

## 使用示例

### 示例1: REST API 幂等性

```java
@RestController
public class PaymentController {
    
    @PostMapping("/pay")
    @Idempotent
    public ResponseEntity<PaymentResponse> pay(@RequestBody PaymentRequest request) {
        PaymentResponse response = paymentService.process(request);
        return ResponseEntity.ok(response);
    }
}
```

### 示例2: 服务方法幂等性

```java
@Service
public class OrderService {
    
    @Idempotent
    public Order createOrder(OrderRequest request) {
        // 创建订单逻辑
        return orderRepository.save(order);
    }
    
    @Idempotent
    public void updateOrder(String orderId, @IdempotencyKey OrderUpdateRequest update) {
        // orderId 将用作幂等性键
        orderRepository.update(orderId, update);
    }
}
```

### 示例3: 使用函数式API处理复杂场景

```java
@Service
public class BatchProcessor {
    
    public void processBatch(List<Item> items) {
        items.forEach(item -> {
            Idempotency.makeIdempotent(
                item.getId(),
                () -> processItem(item),
                Void.class
            );
        });
    }
}
```

## 架构说明

### 核心组件

1. **Idempotency** - 主入口类，提供配置和函数式API
2. **IdempotencyHandler** - 核心处理逻辑
3. **BasePersistenceStore** - 持久化存储抽象基类
4. **InMemoryPersistenceStore** - 内存存储实现（默认）
5. **RedisPersistenceStore** - Redis 存储实现
6. **IdempotentAspect** - Spring AOP 切面，处理注解

### 工作流程

1. 方法调用被 `@Idempotent` 注解拦截
2. 提取幂等性键（从参数或使用 `@IdempotencyKey`）
3. 检查缓存和持久化存储
4. 如果存在记录，返回缓存结果
5. 如果不存在，执行业务逻辑并保存结果

## 注意事项

1. **ExecutionContext** - 需要注册 ExecutionContext 以启用超时处理（可选）
2. **存储选择** - 生产环境建议使用 Redis
3. **键的选择** - 确保幂等性键能够唯一标识操作
4. **异常处理** - 业务逻辑失败时会清理"进行中"记录，允许重试

## 与原模块的差异

1. **Context抽象** - 使用 `ExecutionContext` 替代 Lambda `Context`
2. **Aspect实现** - 使用 Spring AOP 替代 AspectJ 编译时织入
3. **存储实现** - 提供 Redis 实现替代 DynamoDB
4. **配置方式** - 使用 Spring Boot 配置属性

## 测试

运行测试：

```bash
mvn test
```

## 许可证

Apache License 2.0
