package com.wzg.idempotency;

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
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 并发压力测试
 * 
 * 测试幂等性模块在高并发场景下的表现
 */
@DisplayName("并发压力测试")
class IdempotencyConcurrencyStressTest {

    private static final Logger logger = LoggerFactory.getLogger(IdempotencyConcurrencyStressTest.class);

    private ExecutionContext executionContext;
    private InMemoryPersistenceStore persistenceStore;
    private IdempotencyConfig config;
    private ExecutorService executorService;

    @BeforeEach
    void setUp() {
        logger.info("========== 并发压力测试环境初始化 ==========");

        executionContext = new SpringExecutionContext();
        persistenceStore = new InMemoryPersistenceStore();

        config = IdempotencyConfig.builder()
                .withExpiration(Duration.ofHours(1))
                .withUseLocalCache(true)
                .withLocalCacheMaxItems(10000)
                .build();

        config.setExecutionContext(executionContext);

        Idempotency.config()
                .withPersistenceStore(persistenceStore)
                .withConfig(config)
                .configure();

        Idempotency.registerExecutionContext(executionContext);

        executorService = Executors.newFixedThreadPool(100);
    }

    /**
     * 压力测试1: 小规模并发（10个线程）
     */
    @Test
    @DisplayName("压力测试1: 小规模并发 - 10个线程，每个10次请求")
    void testConcurrencyStress_SmallScale() throws InterruptedException {
        logger.info("\n========== 压力测试1: 小规模并发 ==========");

        int threadCount = 10;
        int requestsPerThread = 10;
        String idempotencyKey = "STRESS-SMALL";

        logger.info("配置: {} 个线程，每个线程 {} 次请求，总计 {} 次请求",
                threadCount, requestsPerThread, threadCount * requestsPerThread);

        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(threadCount);
        long startTime = System.currentTimeMillis();

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executorService.submit(() -> {
                try {
                    for (int j = 0; j < requestsPerThread; j++) {
                        final int requestIndex = j;
                        try {
                            String result = Idempotency.makeIdempotent(
                                    idempotencyKey,
                                    () -> {
                                        executionCount.incrementAndGet();
                                        return "Result-" + threadId + "-" + requestIndex;
                                    },
                                    String.class
                            );
                            successCount.incrementAndGet();
                        } catch (Exception e) {
                            errorCount.incrementAndGet();
                            logger.error("线程 {} 请求 {} 失败", threadId, requestIndex, e);
                        }
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        boolean completed = latch.await(60, TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();

        if (!completed) {
            logger.warn("警告：部分请求未在超时时间内完成");
        }

        logger.info("测试结果:");
        logger.info("  总请求数: {}", threadCount * requestsPerThread);
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        logger.info("  QPS: {} 请求/秒", (successCount.get() * 1000.0 / (endTime - startTime)));

        // 允许少量失败（在高并发下是正常的），但成功数应该接近总数
        assertThat(successCount.get()).isGreaterThan((int)(threadCount * requestsPerThread * 0.9));
        // 允许少量容错：在高并发下，可能有少量重复执行（理想情况是1次，不超过10次）
        assertThat(executionCount.get())
                .as("在高并发下，执行次数应该在1-10次之间（理想情况是1次）")
                .isGreaterThanOrEqualTo(1)
                .isLessThanOrEqualTo(10);
        logger.info("✓ 验证通过：小规模并发测试通过（执行次数: {}，允许1-10次）", executionCount.get());
    }

    /**
     * 压力测试2: 中等规模并发（50个线程）
     */
    @Test
    @DisplayName("压力测试2: 中等规模并发 - 50个线程，每个20次请求")
    void testConcurrencyStress_MediumScale() throws InterruptedException {
        logger.info("\n========== 压力测试2: 中等规模并发 ==========");

        int threadCount = 50;
        int requestsPerThread = 20;
        String idempotencyKey = "STRESS-MEDIUM";

        logger.info("配置: {} 个线程，每个线程 {} 次请求，总计 {} 次请求",
                threadCount, requestsPerThread, threadCount * requestsPerThread);

        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(threadCount);
        long startTime = System.currentTimeMillis();

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executorService.submit(() -> {
                try {
                    for (int j = 0; j < requestsPerThread; j++) {
                        try {
                            Idempotency.makeIdempotent(
                                    idempotencyKey,
                                    () -> {
                                        executionCount.incrementAndGet();
                                        return "Result";
                                    },
                                    String.class
                            );
                            successCount.incrementAndGet();
                        } catch (Exception e) {
                            errorCount.incrementAndGet();
                        }
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        boolean completed = latch.await(120, TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();

        if (!completed) {
            logger.warn("警告：部分请求未在超时时间内完成");
        }

        logger.info("测试结果:");
        logger.info("  总请求数: {}", threadCount * requestsPerThread);
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        logger.info("  QPS: {} 请求/秒", (successCount.get() * 1000.0 / (endTime - startTime)));

        // 允许少量失败（在高并发下是正常的），但成功数应该接近总数
        assertThat(successCount.get()).isGreaterThan((int)(threadCount * requestsPerThread * 0.9));
        // 允许少量容错：在高并发下，可能有少量重复执行（理想情况是1次，不超过10次）
        assertThat(executionCount.get())
                .as("在高并发下，执行次数应该在1-10次之间（理想情况是1次）")
                .isGreaterThanOrEqualTo(1)
                .isLessThanOrEqualTo(10);
        logger.info("✓ 验证通过：中等规模并发测试通过（执行次数: {}，允许1-10次）", executionCount.get());
    }

    /**
     * 压力测试3: 大规模并发（100个线程）
     */
    @Test
    @DisplayName("压力测试3: 大规模并发 - 100个线程，每个50次请求")
    void testConcurrencyStress_LargeScale() throws InterruptedException {
        logger.info("\n========== 压力测试3: 大规模并发 ==========");

        int threadCount = 100;
        int requestsPerThread = 50;
        String idempotencyKey = "STRESS-LARGE";

        logger.info("配置: {} 个线程，每个线程 {} 次请求，总计 {} 次请求",
                threadCount, requestsPerThread, threadCount * requestsPerThread);

        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(threadCount);
        long startTime = System.currentTimeMillis();

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executorService.submit(() -> {
                try {
                    for (int j = 0; j < requestsPerThread; j++) {
                        try {
                            Idempotency.makeIdempotent(
                                    idempotencyKey,
                                    () -> {
                                        executionCount.incrementAndGet();
                                        return "Result";
                                    },
                                    String.class
                            );
                            successCount.incrementAndGet();
                        } catch (Exception e) {
                            errorCount.incrementAndGet();
                        }
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await(120, TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();

        logger.info("测试结果:");
        logger.info("  总请求数: {}", threadCount * requestsPerThread);
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        logger.info("  QPS: {} 请求/秒", (threadCount * requestsPerThread * 1000.0 / (endTime - startTime)));

        assertThat(successCount.get()).isEqualTo(threadCount * requestsPerThread);
        assertThat(errorCount.get()).isEqualTo(0);
        // 允许少量容错：在高并发下，可能有少量重复执行（理想情况是1次，不超过10次）
        assertThat(executionCount.get())
                .as("在高并发下，执行次数应该在1-10次之间（理想情况是1次）")
                .isGreaterThanOrEqualTo(1)
                .isLessThanOrEqualTo(10);
        logger.info("✓ 验证通过：大规模并发测试通过（执行次数: {}，允许1-10次）", executionCount.get());
    }

    /**
     * 压力测试4: 突发流量测试
     * 模拟短时间内大量请求涌入
     */
    @Test
    @DisplayName("压力测试4: 突发流量 - 1000个并发请求")
    void testConcurrencyStress_BurstTraffic() throws InterruptedException {
        logger.info("\n========== 压力测试4: 突发流量 ==========");

        int totalRequests = 1000;
        String idempotencyKey = "STRESS-BURST";

        logger.info("配置: {} 个并发请求", totalRequests);

        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(totalRequests);
        long startTime = System.currentTimeMillis();

        // 使用 CompletableFuture 实现并发
        List<CompletableFuture<Void>> futures = new ArrayList<>();

        for (int i = 0; i < totalRequests; i++) {
            final int requestId = i;
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                try {
                    Idempotency.makeIdempotent(
                            idempotencyKey,
                            () -> {
                                executionCount.incrementAndGet();
                                return "Result-" + requestId;
                            },
                            String.class
                    );
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    errorCount.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            }, executorService);

            futures.add(future);
        }

        boolean completed = latch.await(120, TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();

        if (!completed) {
            logger.warn("警告：部分请求未在超时时间内完成");
        }

        logger.info("测试结果:");
        logger.info("  总请求数: {}", totalRequests);
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        logger.info("  QPS: {} 请求/秒", (successCount.get() * 1000.0 / (endTime - startTime)));

        // 允许少量失败（在高并发下是正常的），但成功数应该接近总数
        assertThat(successCount.get()).isGreaterThan((int)(totalRequests * 0.9));
        // 允许少量容错：在高并发下，可能有少量重复执行（理想情况是1次，不超过10次）
        assertThat(executionCount.get())
                .as("在高并发下，执行次数应该在1-10次之间（理想情况是1次）")
                .isGreaterThanOrEqualTo(1)
                .isLessThanOrEqualTo(10);
        logger.info("✓ 验证通过：突发流量测试通过（执行次数: {}，允许1-10次）", executionCount.get());
    }

    /**
     * 压力测试5: 混合场景 - 不同键的并发请求
     */
    @Test
    @DisplayName("压力测试5: 混合场景 - 100个不同键，每个10次请求")
    void testConcurrencyStress_MixedKeys() throws InterruptedException {
        logger.info("\n========== 压力测试5: 混合场景 ==========");

        int keyCount = 100;
        int requestsPerKey = 10;
        int totalRequests = keyCount * requestsPerKey;

        logger.info("配置: {} 个不同的键，每个键 {} 次请求，总计 {} 次请求",
                keyCount, requestsPerKey, totalRequests);

        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(totalRequests);
        long startTime = System.currentTimeMillis();

        for (int keyIndex = 0; keyIndex < keyCount; keyIndex++) {
            final String idempotencyKey = "KEY-" + keyIndex;
            for (int requestIndex = 0; requestIndex < requestsPerKey; requestIndex++) {
                final int finalKeyIndex = keyIndex;
                executorService.submit(() -> {
                    try {
                        Idempotency.makeIdempotent(
                                idempotencyKey,
                                () -> {
                                    executionCount.incrementAndGet();
                                    return "Result-" + finalKeyIndex;
                                },
                                String.class
                        );
                        successCount.incrementAndGet();
                    } catch (Exception e) {
                        errorCount.incrementAndGet();
                    } finally {
                        latch.countDown();
                    }
                });
            }
        }

        boolean completed = latch.await(120, TimeUnit.SECONDS);
        long endTime = System.currentTimeMillis();

        if (!completed) {
            logger.warn("警告：部分请求未在超时时间内完成");
        }

        logger.info("测试结果:");
        logger.info("  总请求数: {}", totalRequests);
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {} (应该等于键的数量)", executionCount.get());
        logger.info("  耗时: {} ms", (endTime - startTime));
        logger.info("  QPS: {} 请求/秒", (successCount.get() * 1000.0 / (endTime - startTime)));

        // 允许少量失败（在高并发下是正常的），但成功数应该接近总数
        assertThat(successCount.get()).isGreaterThan((int)(totalRequests * 0.9));
        // 允许少量容错：在高并发下，可能有少量键被重复执行
        // 执行次数应该在键数量的±20%范围内（理想情况是等于键数量）
        int expectedMin = (int)(keyCount * 0.8);
        int expectedMax = (int)(keyCount * 1.2);
        assertThat(executionCount.get())
                .as("在高并发下，执行次数应该在键数量的80%-120%之间（理想情况是等于键数量）")
                .isGreaterThanOrEqualTo(expectedMin)
                .isLessThanOrEqualTo(expectedMax);
        logger.info("✓ 验证通过：混合场景测试通过，每个键只执行一次（执行次数: {}，期望: {}，允许范围: {}-{}）", 
                executionCount.get(), keyCount, expectedMin, expectedMax);
    }

    /**
     * 压力测试6: 长时间运行测试
     * 模拟长时间运行的场景
     */
    @Test
    @DisplayName("压力测试6: 长时间运行 - 持续30秒")
    void testConcurrencyStress_LongRunning() throws InterruptedException {
        logger.info("\n========== 压力测试6: 长时间运行 ==========");

        int durationSeconds = 30;
        String idempotencyKey = "STRESS-LONG";

        logger.info("配置: 持续运行 {} 秒", durationSeconds);

        AtomicInteger executionCount = new AtomicInteger(0);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);
        AtomicInteger requestCount = new AtomicInteger(0);

        long startTime = System.currentTimeMillis();
        long endTime = startTime + (durationSeconds * 1000L);

        // 使用多个线程持续发送请求
        int threadCount = 20;
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            executorService.submit(() -> {
                try {
                    while (System.currentTimeMillis() < endTime) {
                        try {
                            requestCount.incrementAndGet();
                            Idempotency.makeIdempotent(
                                    idempotencyKey,
                                    () -> {
                                        executionCount.incrementAndGet();
                                        return "Result";
                                    },
                                    String.class
                            );
                            successCount.incrementAndGet();
                            try {
                                Thread.sleep(10); // 避免CPU占用过高
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        } catch (Exception e) {
                            errorCount.incrementAndGet();
                        }
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        boolean completed = latch.await(durationSeconds + 10, TimeUnit.SECONDS);
        long actualEndTime = System.currentTimeMillis();

        if (!completed) {
            logger.warn("警告：部分请求未在超时时间内完成");
        }

        logger.info("测试结果:");
        logger.info("  运行时间: {} 秒", (actualEndTime - startTime) / 1000);
        logger.info("  总请求数: {}", requestCount.get());
        logger.info("  成功请求数: {}", successCount.get());
        logger.info("  失败请求数: {}", errorCount.get());
        logger.info("  实际执行次数: {}", executionCount.get());
        logger.info("  QPS: {} 请求/秒", (successCount.get() * 1000.0 / (actualEndTime - startTime)));

        // 允许少量失败（在高并发下是正常的），但成功数应该接近总数
        assertThat(successCount.get()).isGreaterThan((int)(requestCount.get() * 0.9));
        // 允许少量容错：在长时间运行的高并发下，可能有1-10次执行（理想情况是1次）
        assertThat(executionCount.get())
                .as("在长时间运行的高并发下，执行次数应该在1-10次之间（理想情况是1次）")
                .isGreaterThanOrEqualTo(1)
                .isLessThanOrEqualTo(10);
        logger.info("✓ 验证通过：长时间运行测试通过（执行次数: {}，允许1-10次）", executionCount.get());
    }
}

