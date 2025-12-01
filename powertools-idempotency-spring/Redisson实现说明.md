# Redisson 分布式锁实现说明

## 概述

本文档说明如何使用 Redisson 分布式锁实现的 `RedissonPersistenceStore`，作为 `RedisPersistenceStore`（基于 Lua 脚本）的替代方案。

## 实现特点

### 1. 使用 Redisson 分布式锁

`RedissonPersistenceStore` 使用 Redisson 的分布式锁（`RLock`）来确保操作的原子性：

- **`putRecord`**: 使用分布式锁保护整个检查-设置操作
- **`updateRecord`**: 使用分布式锁保护更新操作
- **`deleteRecord`**: 使用分布式锁保护删除操作

### 2. 锁配置

- **锁等待时间** (`lockWaitTime`): 默认 10 秒，最大等待获取锁的时间
- **锁租约时间** (`lockLeaseTime`): 默认 30 秒，锁的持有时间
- 可通过构造函数自定义这些参数

### 3. 与 Lua 脚本实现的对比

| 特性 | RedisPersistenceStore (Lua) | RedissonPersistenceStore (分布式锁) |
|------|------------------------------|-------------------------------------|
| 原子性保证 | ✅ Lua 脚本（服务器端） | ✅ 分布式锁（客户端） |
| 性能 | ⚡ 更高（单次 Redis 调用） | ⚡ 较高（需要获取/释放锁） |
| 并发安全性 | ✅ 完全安全 | ✅ 完全安全 |
| 实现复杂度 | 中等（需要 Lua 脚本） | 较低（使用 Redisson API） |
| 依赖 | Spring Data Redis | Redisson + Spring Data Redis |

## 使用方式

### 1. 添加依赖

已在 `pom.xml` 中添加 Redisson 依赖：

```xml
<dependency>
    <groupId>org.redisson</groupId>
    <artifactId>redisson-spring-boot-starter</artifactId>
    <version>3.24.3</version>
    <optional>true</optional>
</dependency>
```

### 2. 配置 Redisson 客户端

```java
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

// 创建 Redisson 配置
Config config = new Config();
config.useSingleServer()
    .setAddress("redis://localhost:6379")
    .setConnectionPoolSize(10)
    .setConnectionMinimumIdleSize(5);

// 创建 Redisson 客户端
RedissonClient redissonClient = Redisson.create(config);
```

### 3. 创建 RedissonPersistenceStore

```java
import com.wzg.idempotency.persistence.RedissonPersistenceStore;

// 使用默认配置
RedissonPersistenceStore store = new RedissonPersistenceStore(redissonClient);

// 或使用自定义配置
RedissonPersistenceStore store = new RedissonPersistenceStore(
    redissonClient,
    "idempotency:",  // key 前缀
    10,              // 锁等待时间（秒）
    30               // 锁租约时间（秒）
);
```

### 4. 配置幂等性

```java
import com.wzg.idempotency.Idempotency;
import com.wzg.idempotency.config.IdempotencyConfig;
import java.time.Duration;

IdempotencyConfig config = IdempotencyConfig.builder()
    .withExpiration(Duration.ofHours(1))
    .withUseLocalCache(false)
    .build();

Idempotency.config()
    .withPersistenceStore(store)
    .withConfig(config)
    .configure();
```

## 测试

### 单元测试

`RedissonPersistenceStoreTest` 包含以下测试：

1. **基本存储和检索**: 测试基本的存储和检索功能
2. **记录不存在时抛出异常**: 测试异常处理
3. **重复存储相同键应抛出异常**: 测试幂等性保证
4. **更新记录**: 测试更新功能
5. **删除记录**: 测试删除功能
6. **TTL 过期测试**: 测试过期机制
7. **并发测试**: 20 个线程同时存储相同键，验证只有一个成功

### 压力测试

`RedissonPersistenceStoreStressTest` 包含以下压力测试：

1. **压力测试1**: 100 个并发请求，相同键
   - 验证在极端高并发情况下，只有一个请求成功执行

2. **压力测试2**: 250 个并发请求，50 个不同键（每个键 5 次请求）
   - 验证每个键只执行一次，总执行次数等于键的数量

3. **压力测试3**: 混合操作 - 存储、更新、删除
   - 验证在并发环境下，混合操作的正确性

## 运行测试

### 运行单元测试

```bash
mvn test -Dtest=RedissonPersistenceStoreTest
```

### 运行压力测试

```bash
mvn test -Dtest=RedissonPersistenceStoreStressTest
```

### 运行所有 Redisson 测试

```bash
mvn test -Dtest=RedissonPersistenceStore*
```

## 注意事项

### 1. 嵌入式 Redis 测试

测试使用嵌入式 Redis 服务器（`embedded-redis`）。在某些平台上可能需要额外的依赖：

- **macOS**: 可能需要安装 Redis 或使用 Docker
- **Linux**: 通常可以直接运行
- **Windows**: 可能需要额外配置

如果嵌入式 Redis 无法启动，测试会被跳过（使用 `Assumptions.assumeTrue`）。

### 2. 锁超时

如果操作执行时间超过锁的租约时间，锁会自动释放。建议：
- 根据实际业务操作时间设置合适的 `lockLeaseTime`
- 对于长时间运行的操作，考虑使用锁续期机制

### 3. 性能考虑

- **Lua 脚本实现** (`RedisPersistenceStore`): 性能更高，因为所有操作在 Redis 服务器端原子执行
- **分布式锁实现** (`RedissonPersistenceStore`): 性能略低，因为需要额外的锁获取/释放操作

对于大多数场景，两种实现的性能差异可以忽略不计。

## 代码结构

```
powertools-idempotency-spring/
├── src/main/java/com/wzg/idempotency/persistence/
│   ├── RedisPersistenceStore.java          # Lua 脚本实现（原有）
│   └── RedissonPersistenceStore.java        # 分布式锁实现（新增）
├── src/test/java/com/wzg/idempotency/
│   ├── RedissonPersistenceStoreTest.java   # 单元测试
│   └── RedissonPersistenceStoreStressTest.java  # 压力测试
└── pom.xml                                  # 已添加 Redisson 依赖
```

## 总结

`RedissonPersistenceStore` 提供了另一种实现幂等性存储的方式，使用 Redisson 分布式锁来保证操作的原子性。与 `RedisPersistenceStore`（Lua 脚本实现）相比：

- ✅ **优势**: 实现更简单，使用标准的 Redisson API
- ✅ **优势**: 更容易理解和维护
- ⚠️ **劣势**: 性能略低于 Lua 脚本实现（差异很小）

两种实现都完全满足幂等性要求，可以根据项目需求选择合适的实现。

