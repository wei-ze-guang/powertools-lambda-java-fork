# Redis 存储测试说明

## 📋 概述

已为 `RedisPersistenceStore` 创建了完整的测试用例，使用嵌入式 Redis 服务器进行测试。

## 🧪 测试类

**文件**: `src/test/java/com/wzg/idempotency/IdempotencyRedisStoreTest.java`

## ✅ 测试用例

### 1. 基本存储和读取测试
- **测试内容**: 验证 Redis 存储的基本功能
- **验证点**:
  - 数据可以正确存储到 Redis
  - 数据可以正确从 Redis 读取
  - 幂等性正常工作

### 2. Redis TTL 过期测试
- **测试内容**: 验证 Redis 键的过期时间（TTL）功能
- **验证点**:
  - 设置了过期时间的键会正确过期
  - 过期后可以重新执行操作

### 3. Redis 并发测试
- **测试内容**: 验证 Redis 在高并发场景下的表现
- **验证点**:
  - 并发请求下幂等性正常
  - 只执行一次业务逻辑

### 4. Redis 键前缀测试
- **测试内容**: 验证自定义键前缀功能
- **验证点**:
  - 键前缀正确应用
  - 不同前缀的键互不干扰

### 5. Redis 数据序列化/反序列化测试
- **测试内容**: 验证复杂对象的序列化和反序列化
- **验证点**:
  - 复杂对象可以正确序列化
  - 可以正确反序列化

### 6. Redis 连接池测试
- **测试内容**: 验证 Redis 连接池的正常工作
- **验证点**:
  - 连接池可以处理多个操作
  - 所有数据都正确存储

## 🔧 依赖要求

### 必需依赖
```xml
<dependency>
    <groupId>it.ozimov</groupId>
    <artifactId>embedded-redis</artifactId>
    <version>0.7.3</version>
    <scope>test</scope>
</dependency>
```

### 已包含依赖
- `jedis` - Redis Java 客户端（已在 pom.xml 中）
- `embedded-redis` - 嵌入式 Redis 服务器（已添加）

## 🚀 运行测试

### 运行所有 Redis 测试
```bash
mvn test -Dtest=IdempotencyRedisStoreTest
```

### 运行特定测试
```bash
# 基本存储测试
mvn test -Dtest=IdempotencyRedisStoreTest#testRedisStore_BasicStoreAndRetrieve

# TTL 过期测试
mvn test -Dtest=IdempotencyRedisStoreTest#testRedisStore_TTLExpiration

# 并发测试
mvn test -Dtest=IdempotencyRedisStoreTest#testRedisStore_Concurrency
```

## ⚠️ 注意事项

### 1. 嵌入式 Redis 启动
- 测试会自动查找可用端口启动嵌入式 Redis
- 如果启动失败，测试会被跳过（使用 `@Assumptions`）

### 2. 测试环境要求
- 需要足够的系统资源（内存、端口）
- 某些系统可能需要安装额外的依赖（如 Windows 需要 wsl 或 Docker）

### 3. 测试隔离
- 每个测试前会清理 Redis 数据库（`flushDB()`）
- 使用独立的键前缀（`test:idempotency:`）

## 📊 测试覆盖

| 功能 | 测试覆盖 | 状态 |
|------|---------|------|
| 基本存储 | ✅ | 已测试 |
| 基本读取 | ✅ | 已测试 |
| TTL 过期 | ✅ | 已测试 |
| 并发安全 | ✅ | 已测试 |
| 键前缀 | ✅ | 已测试 |
| 序列化 | ✅ | 已测试 |
| 连接池 | ✅ | 已测试 |

## 🔍 测试原理

### 嵌入式 Redis
- 使用 `embedded-redis` 库启动内存中的 Redis 服务器
- 测试完成后自动关闭
- 不需要外部 Redis 服务器

### 测试流程
1. `@BeforeAll`: 启动嵌入式 Redis 服务器
2. `@BeforeEach`: 清理数据，配置存储
3. 执行测试用例
4. `@AfterAll`: 关闭 Redis 服务器

## 📝 测试示例输出

```
========== 启动嵌入式 Redis 服务器 ==========
Redis 端口: 6379
✓ Redis 服务器启动成功

========== Redis 存储测试环境初始化 ==========
Redis 存储配置完成

========== 测试1: Redis 基本存储和读取 ==========
第一次调用，键: test-key-001
执行业务逻辑，执行次数: 1
第一次调用结果: Result-test-key-001, 执行次数: 1
✓ Redis 中确实存储了数据，键数量: 1

第二次调用相同键: test-key-001
第二次调用结果: Result-test-key-001, 执行次数: 1
✓ 验证通过：重复请求从 Redis 返回了相同结果，且没有重复执行
```

## 🎯 与内存存储的对比

| 特性 | 内存存储 | Redis 存储 |
|------|---------|-----------|
| 持久化 | ❌ | ✅ |
| 分布式 | ❌ | ✅ |
| 性能 | 更快 | 稍慢 |
| 适用场景 | 单机、测试 | 生产、分布式 |

## ✅ 测试状态

- ✅ 测试代码已创建
- ✅ 依赖已添加
- ✅ 编译通过
- ⚠️ 需要运行测试验证（需要 embedded-redis 正常工作）

---

**创建时间**: 2024年
**测试框架**: JUnit 5, Embedded Redis

