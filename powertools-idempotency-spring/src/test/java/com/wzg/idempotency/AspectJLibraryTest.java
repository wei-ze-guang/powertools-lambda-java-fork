package com.wzg.idempotency;

import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AspectJ库功能测试
 * 
 * 本测试类专门用于测试AspectJ库本身的功能，验证：
 * 1. AspectJ是否能正常工作
 * 2. 各种通知类型（@Before、@After、@Around、@AfterReturning、@AfterThrowing）
 * 3. 切点表达式（Pointcut Expression）
 * 4. 切面优先级
 * 5. 方法拦截和参数访问
 * 6. 异常处理
 * 
 * 这些测试不依赖项目的业务逻辑，纯粹测试AspectJ库的功能
 */
@SpringBootTest(classes = {AspectJLibraryTest.TestConfiguration.class})
@DisplayName("AspectJ库功能测试")
class AspectJLibraryTest {

    private static final Logger logger = LoggerFactory.getLogger(AspectJLibraryTest.class);

    @Autowired
    private TestService testService;

    @Autowired
    private AspectExecutionTracker executionTracker;

    @BeforeEach
    void setUp() {
        executionTracker.clear();
        logger.info("========== AspectJ库测试环境初始化 ==========");
    }

    /**
     * 测试1：验证@Before通知是否正常工作
     */
    @Test
    @DisplayName("测试1：@Before通知")
    void testBeforeAdvice() {
        logger.info("\n========== 测试1：@Before通知 ==========");
        
        logger.info("调用 testService.method1()");
        String result = testService.method1("test-param");
        
        logger.info("返回结果: {}", result);
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证@Before通知被执行
        assertThat(executionTracker.getRecords()).contains("Before: method1");
        assertThat(executionTracker.getRecords()).contains("Method: method1");
        assertThat(result).isEqualTo("method1-result");
        
        logger.info("✓ @Before通知正常工作");
    }

    /**
     * 测试2：验证@After通知是否正常工作
     */
    @Test
    @DisplayName("测试2：@After通知")
    void testAfterAdvice() {
        logger.info("\n========== 测试2：@After通知 ==========");
        
        logger.info("调用 testService.method2()");
        String result = testService.method2("test-param");
        
        logger.info("返回结果: {}", result);
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证@After通知被执行（无论方法是否抛出异常都会执行）
        assertThat(executionTracker.getRecords()).contains("After: method2");
        assertThat(executionTracker.getRecords()).contains("Method: method2");
        
        logger.info("✓ @After通知正常工作");
    }

    /**
     * 测试3：验证@Around通知是否正常工作
     */
    @Test
    @DisplayName("测试3：@Around通知")
    void testAroundAdvice() {
        logger.info("\n========== 测试3：@Around通知 ==========");
        
        logger.info("调用 testService.method3()");
        String result = testService.method3("test-param");
        
        logger.info("返回结果: {}", result);
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证@Around通知被执行（可以控制是否执行原方法）
        assertThat(executionTracker.getRecords()).contains("Around: before proceed");
        assertThat(executionTracker.getRecords()).contains("Method: method3");
        assertThat(executionTracker.getRecords()).contains("Around: after proceed");
        assertThat(result).isEqualTo("method3-result");
        
        logger.info("✓ @Around通知正常工作");
    }

    /**
     * 测试4：验证@AfterReturning通知是否正常工作
     */
    @Test
    @DisplayName("测试4：@AfterReturning通知")
    void testAfterReturningAdvice() {
        logger.info("\n========== 测试4：@AfterReturning通知 ==========");
        
        logger.info("调用 testService.method4()");
        String result = testService.method4("test-param");
        
        logger.info("返回结果: {}", result);
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证@AfterReturning通知被执行（只在方法正常返回时执行）
        assertThat(executionTracker.getRecords()).contains("AfterReturning: method4");
        assertThat(executionTracker.getRecords()).contains("Return value: method4-result");
        
        logger.info("✓ @AfterReturning通知正常工作");
    }

    /**
     * 测试5：验证@AfterThrowing通知是否正常工作
     */
    @Test
    @DisplayName("测试5：@AfterThrowing通知")
    void testAfterThrowingAdvice() {
        logger.info("\n========== 测试5：@AfterThrowing通知 ==========");
        
        logger.info("调用 testService.methodThrowsException()");
        
        try {
            testService.methodThrowsException("test-param");
        } catch (RuntimeException e) {
            logger.info("捕获异常: {}", e.getMessage());
        }
        
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证@AfterThrowing通知被执行（只在方法抛出异常时执行）
        assertThat(executionTracker.getRecords()).contains("AfterThrowing: methodThrowsException");
        assertThat(executionTracker.getRecords()).contains("Exception: Test exception");
        
        logger.info("✓ @AfterThrowing通知正常工作");
    }

    /**
     * 测试6：验证切点表达式 - 匹配特定方法名
     */
    @Test
    @DisplayName("测试6：切点表达式 - 方法名匹配")
    void testPointcutExpression_MethodName() {
        logger.info("\n========== 测试6：切点表达式 - 方法名匹配 ==========");
        
        logger.info("调用 testService.method1()");
        testService.method1("param1");
        
        logger.info("调用 testService.method2()");
        testService.method2("param2");
        
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证只有method1被拦截（切点表达式只匹配method1）
        assertThat(executionTracker.getRecords()).contains("Pointcut: method1");
        assertThat(executionTracker.getRecords()).doesNotContain("Pointcut: method2");
        
        logger.info("✓ 切点表达式正常工作");
    }

    /**
     * 测试7：验证切点表达式 - 匹配所有方法
     */
    @Test
    @DisplayName("测试7：切点表达式 - 匹配所有方法")
    void testPointcutExpression_AllMethods() {
        logger.info("\n========== 测试7：切点表达式 - 匹配所有方法 ==========");
        
        logger.info("调用 testService.method1()");
        testService.method1("param1");
        
        logger.info("调用 testService.method2()");
        testService.method2("param2");
        
        logger.info("调用 testService.method3()");
        testService.method3("param3");
        
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证所有方法都被拦截
        assertThat(executionTracker.getRecords()).contains("AllMethods: method1");
        assertThat(executionTracker.getRecords()).contains("AllMethods: method2");
        assertThat(executionTracker.getRecords()).contains("AllMethods: method3");
        
        logger.info("✓ 切点表达式匹配所有方法正常工作");
    }

    /**
     * 测试8：验证访问方法参数
     */
    @Test
    @DisplayName("测试8：访问方法参数")
    void testAccessMethodParameters() {
        logger.info("\n========== 测试8：访问方法参数 ==========");
        
        logger.info("调用 testService.methodWithParam(\"test-value\")");
        testService.methodWithParam("test-value");
        
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证切面能够访问方法参数
        assertThat(executionTracker.getRecords()).contains("Parameter: test-value");
        
        logger.info("✓ 访问方法参数正常工作");
    }

    /**
     * 测试9：验证@Around可以修改返回值
     */
    @Test
    @DisplayName("测试9：@Around修改返回值")
    void testAroundModifyReturnValue() {
        logger.info("\n========== 测试9：@Around修改返回值 ==========");
        
        logger.info("调用 testService.method5()");
        String result = testService.method5("original");
        
        logger.info("返回结果: {}", result);
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证@Around修改了返回值
        assertThat(result).isEqualTo("MODIFIED: original");
        assertThat(executionTracker.getRecords()).contains("Around: modifying return value");
        
        logger.info("✓ @Around修改返回值正常工作");
    }

    /**
     * 测试10：验证切面优先级
     */
    @Test
    @DisplayName("测试10：切面优先级")
    void testAspectOrder() {
        logger.info("\n========== 测试10：切面优先级 ==========");
        
        logger.info("调用 testService.method6()");
        testService.method6("test");
        
        logger.info("执行记录: {}", executionTracker.getRecords());
        
        // 验证切面按优先级执行
        List<String> records = executionTracker.getRecords();
        int order1Index = records.indexOf("Order1: method6");
        int order2Index = records.indexOf("Order2: method6");
        
        assertThat(order1Index).isLessThan(order2Index);
        logger.info("✓ 切面优先级正常工作（Order1在Order2之前执行）");
    }

    // ========== 测试配置 ==========

    @Configuration
    @EnableAspectJAutoProxy
    static class TestConfiguration {
        @Bean
        public TestService testService() {
            return new TestService();
        }

        @Bean
        public AspectExecutionTracker executionTracker() {
            return new AspectExecutionTracker();
        }

        @Bean
        public TestAspect1 testAspect1(AspectExecutionTracker tracker) {
            return new TestAspect1(tracker);
        }

        @Bean
        public TestAspect2 testAspect2(AspectExecutionTracker tracker) {
            return new TestAspect2(tracker);
        }

        @Bean
        public TestAspect3 testAspect3(AspectExecutionTracker tracker) {
            return new TestAspect3(tracker);
        }

        @Bean
        public TestAspect4 testAspect4(AspectExecutionTracker tracker) {
            return new TestAspect4(tracker);
        }

        @Bean
        public TestAspect5 testAspect5(AspectExecutionTracker tracker) {
            return new TestAspect5(tracker);
        }

        @Bean
        public OrderAspect1 orderAspect1(AspectExecutionTracker tracker) {
            return new OrderAspect1(tracker);
        }

        @Bean
        public OrderAspect2 orderAspect2(AspectExecutionTracker tracker) {
            return new OrderAspect2(tracker);
        }
    }

    // ========== 测试服务 ==========

    @Service
    static class TestService {
        public String method1(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: method1");
            return "method1-result";
        }

        public String method2(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: method2");
            return "method2-result";
        }

        public String method3(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: method3");
            return "method3-result";
        }

        public String method4(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: method4");
            return "method4-result";
        }

        public String method5(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: method5");
            return param;
        }

        public String method6(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: method6");
            return "method6-result";
        }

        public void methodThrowsException(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: methodThrowsException");
            throw new RuntimeException("Test exception");
        }

        public void methodWithParam(String param) {
            AspectExecutionTracker.getInstance().addRecord("Method: methodWithParam");
        }
    }

    // ========== 执行记录追踪器 ==========

    @Component
    static class AspectExecutionTracker {
        private static AspectExecutionTracker instance;
        private final List<String> records = new ArrayList<>();

        public AspectExecutionTracker() {
            instance = this;
        }

        public static AspectExecutionTracker getInstance() {
            return instance;
        }

        public void addRecord(String record) {
            records.add(record);
            logger.debug("执行记录: {}", record);
        }

        public List<String> getRecords() {
            return new ArrayList<>(records);
        }

        public void clear() {
            records.clear();
        }
    }

    // ========== 测试切面1：@Before ==========

    @Aspect
    @Component
    static class TestAspect1 {
        private final AspectExecutionTracker tracker;

        public TestAspect1(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @Before("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method1(..))")
        public void beforeMethod1(JoinPoint joinPoint) {
            tracker.addRecord("Before: method1");
            logger.info("  [AspectJ] @Before通知执行: {}", joinPoint.getSignature().getName());
        }
    }

    // ========== 测试切面2：@After ==========

    @Aspect
    @Component
    static class TestAspect2 {
        private final AspectExecutionTracker tracker;

        public TestAspect2(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @After("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method2(..))")
        public void afterMethod2(JoinPoint joinPoint) {
            tracker.addRecord("After: method2");
            logger.info("  [AspectJ] @After通知执行: {}", joinPoint.getSignature().getName());
        }
    }

    // ========== 测试切面3：@Around ==========

    @Aspect
    @Component
    static class TestAspect3 {
        private final AspectExecutionTracker tracker;

        public TestAspect3(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @Around("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method3(..))")
        public Object aroundMethod3(ProceedingJoinPoint pjp) throws Throwable {
            tracker.addRecord("Around: before proceed");
            logger.info("  [AspectJ] @Around通知执行: 方法执行前");
            
            Object result = pjp.proceed();
            
            tracker.addRecord("Around: after proceed");
            logger.info("  [AspectJ] @Around通知执行: 方法执行后，返回值: {}", result);
            
            return result;
        }
    }

    // ========== 测试切面4：@AfterReturning ==========

    @Aspect
    @Component
    static class TestAspect4 {
        private final AspectExecutionTracker tracker;

        public TestAspect4(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @AfterReturning(
            pointcut = "execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method4(..))",
            returning = "result"
        )
        public void afterReturningMethod4(JoinPoint joinPoint, Object result) {
            tracker.addRecord("AfterReturning: method4");
            tracker.addRecord("Return value: " + result);
            logger.info("  [AspectJ] @AfterReturning通知执行: 返回值 = {}", result);
        }
    }

    // ========== 测试切面5：@AfterThrowing 和 @Around修改返回值 ==========

    @Aspect
    @Component
    static class TestAspect5 {
        private final AspectExecutionTracker tracker;

        public TestAspect5(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @AfterThrowing(
            pointcut = "execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.methodThrowsException(..))",
            throwing = "ex"
        )
        public void afterThrowingMethod(JoinPoint joinPoint, Exception ex) {
            tracker.addRecord("AfterThrowing: methodThrowsException");
            tracker.addRecord("Exception: " + ex.getMessage());
            logger.info("  [AspectJ] @AfterThrowing通知执行: 异常 = {}", ex.getMessage());
        }

        @Around("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method5(..))")
        public Object aroundMethod5(ProceedingJoinPoint pjp) throws Throwable {
            Object result = pjp.proceed();
            String modifiedResult = "MODIFIED: " + result;
            tracker.addRecord("Around: modifying return value");
            logger.info("  [AspectJ] @Around修改返回值: {} -> {}", result, modifiedResult);
            return modifiedResult;
        }

        @Pointcut("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method1(..))")
        public void method1Pointcut() {}

        @Before("method1Pointcut()")
        public void beforeMethod1Pointcut(JoinPoint joinPoint) {
            tracker.addRecord("Pointcut: method1");
            logger.info("  [AspectJ] 使用@Pointcut定义的切点: method1");
        }

        @Before("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method*(..))")
        public void beforeAllMethods(JoinPoint joinPoint) {
            String methodName = joinPoint.getSignature().getName();
            tracker.addRecord("AllMethods: " + methodName);
            logger.info("  [AspectJ] 匹配所有method*方法: {}", methodName);
        }

        @Before("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.methodWithParam(String)) && args(param)")
        public void beforeMethodWithParam(JoinPoint joinPoint, String param) {
            tracker.addRecord("Parameter: " + param);
            logger.info("  [AspectJ] 访问方法参数: {}", param);
        }
    }

    // ========== 测试切面优先级 ==========

    @Aspect
    @Component
    @org.springframework.core.annotation.Order(1)
    static class OrderAspect1 {
        private final AspectExecutionTracker tracker;

        public OrderAspect1(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @Before("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method6(..))")
        public void beforeMethod6(JoinPoint joinPoint) {
            tracker.addRecord("Order1: method6");
            logger.info("  [AspectJ] Order1切面执行: {}", joinPoint.getSignature().getName());
        }
    }

    @Aspect
    @Component
    @org.springframework.core.annotation.Order(2)
    static class OrderAspect2 {
        private final AspectExecutionTracker tracker;

        public OrderAspect2(AspectExecutionTracker tracker) {
            this.tracker = tracker;
        }

        @Before("execution(* com.wzg.idempotency.AspectJLibraryTest.TestService.method6(..))")
        public void beforeMethod6(JoinPoint joinPoint) {
            tracker.addRecord("Order2: method6");
            logger.info("  [AspectJ] Order2切面执行: {}", joinPoint.getSignature().getName());
        }
    }
}

