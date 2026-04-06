package com.wzg.idempotency.aspect;

import com.wzg.idempotency.annotation.IdempotencyKey;
import com.wzg.idempotency.annotation.Idempotent;
import com.wzg.idempotency.config.IdempotencyConfig;
import com.wzg.idempotency.core.ExecutionContext;
import com.wzg.idempotency.core.IdempotencyHandler;
import com.wzg.idempotency.core.JsonConfig;
import com.wzg.idempotency.exception.IdempotencyConfigurationException;
import com.wzg.idempotency.persistence.BasePersistenceStore;
import com.fasterxml.jackson.databind.JsonNode;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;

/**
 * 幂等性切面处理器
 * 
 * 核心思路：
 * 1. 使用 Spring AOP 拦截被 @Idempotent 注解标记的方法
 * 2. 从方法参数中提取 payload（负载数据），用于生成幂等性键
 * 3. 创建 IdempotencyHandler 来处理幂等性逻辑：
 *    - 检查是否已执行过相同请求（通过幂等性键）
 *    - 如果已执行过，直接返回缓存的结果
 *    - 如果未执行过，执行方法并将结果缓存
 * 
 * 工作流程：
 * 方法调用 -> AOP 拦截 -> 提取 payload -> 创建 IdempotencyHandler -> 处理幂等性 -> 返回结果
 * 
 * 与幂等性模块的关系：
 * - 这是 Spring Boot 环境下使用幂等性的入口点
 * - 通过注解方式简化使用，开发者只需在方法上添加 @Idempotent 注解即可
 * - 依赖 IdempotencyHandler 来执行实际的幂等性逻辑
 * - 依赖 BasePersistenceStore 来存储和检索幂等性记录
 * - 依赖 IdempotencyConfig 来获取配置信息
 */
@Aspect
@Component
public class IdempotentAspect {
    private static final Logger LOG = LoggerFactory.getLogger(IdempotentAspect.class);

    /**
     * 执行上下文（可选）
     * 用于获取函数执行的相关信息，如函数名、剩余执行时间等
     * required = false 表示如果 Spring 容器中没有该 Bean，也不会报错
     */
    @Autowired(required = false)
    private ExecutionContext executionContext;

    /**
     * 持久化存储接口
     * 用于存储和检索幂等性记录（如 RedisPersistenceStore、RedissonPersistenceStore）
     * 这是幂等性模块的核心组件，负责在持久化层保存执行结果
     */
    @Autowired
    private BasePersistenceStore persistenceStore;

    /**
     * 幂等性配置
     * 包含过期时间、本地缓存、JMESPath 等配置信息
     * 这些配置决定了幂等性行为的具体表现
     */
    @Autowired
    private IdempotencyConfig idempotencyConfig;

    /**
     * 切点定义：拦截所有被 @Idempotent 注解标记的方法
     * 
     * <h3>为什么方法需要参数？</h3>
     * <p>虽然这个方法的方法体是空的，但参数 {@code idempotent} 有重要作用：</p>
     * <ol>
     *   <li><b>绑定注解实例：</b>参数名 {@code idempotent} 在切点表达式中被引用，
     *       用于将方法上的 {@code @Idempotent} 注解实例绑定到这个参数</li>
     *   <li><b>传递给通知方法：</b>在 {@code @Around}、{@code @Before} 等通知方法中，
     *       可以通过这个参数访问注解实例，获取注解的属性值（虽然 {@code @Idempotent} 没有属性）</li>
     *   <li><b>AspectJ语法要求：</b>当切点表达式使用 {@code @annotation()} 时，
     *       如果需要在通知方法中访问注解实例，必须在切点方法中声明对应的参数</li>
     * </ol>
     * 
     * <h3>参数传递流程：</h3>
     * <pre>{@code
     * // 1. 切点方法定义（这里）
     * @Pointcut("@annotation(com.wzg.idempotency.annotation.Idempotent)")
     * public void callAt(Idempotent idempotent) { }
     * 
     * // 2. 切点表达式引用参数名
     * @Around("callAt(idempotent) && ...")
     * 
     * // 3. 通知方法接收注解实例
     * public Object around(ProceedingJoinPoint pjp, Idempotent idempotent) {
     *     // 这里可以使用 idempotent 参数（虽然@Idempotent没有属性）
     * }
     * }</pre>
     * 
     * <h3>实际例子：</h3>
     * <p>假设 {@code @Idempotent} 有属性（虽然实际没有）：</p>
     * <pre>{@code
     * @Idempotent(timeout = 1000)  // 假设有这个属性
     * public String processOrder(OrderRequest request) { ... }
     * 
     * // 在通知方法中可以访问：
     * public Object around(ProceedingJoinPoint pjp, Idempotent idempotent) {
     *     int timeout = idempotent.timeout();  // 获取注解属性值
     * }
     * }</pre>
     * 
     * <h3>为什么方法体为空？</h3>
     * <p>{@code @Pointcut} 方法的方法体必须为空，因为：
     * <ul>
     *   <li>切点方法只是定义切点的位置，不执行任何逻辑</li>
     *   <li>实际的匹配逻辑由AspectJ根据切点表达式执行</li>
     *   <li>参数的作用是"绑定"注解实例，而不是在方法体中使用</li>
     * </ul>
     * </p>
     * 
     * <h3>参数名的重要性：</h3>
     * <p>参数名 {@code idempotent} 必须在切点表达式中使用，这样AspectJ才能：
     * <ul>
     *   <li>识别这是一个"绑定参数"（bound parameter）</li>
     *   <li>将匹配到的注解实例传递给通知方法</li>
     *   <li>如果没有在切点表达式中使用参数名，参数会被忽略</li>
     * </ul>
     * </p>
     * 
     * <h3>切点表达式说明：</h3>
     * <p>{@code @annotation(com.wzg.idempotency.annotation.Idempotent)} 的含义：
     * <ul>
     *   <li>{@code @annotation(...)}：匹配带有指定注解的方法</li>
     *   <li>参数 {@code idempotent}：绑定注解实例，可以在通知方法中使用</li>
     *   <li>如果不写参数：{@code @annotation(Idempotent)} 也可以，但无法在通知方法中访问注解实例</li>
     * </ul>
     * </p>
     * 
     * @param idempotent 绑定参数，用于在通知方法中访问 {@code @Idempotent} 注解实例。
     *                   虽然 {@code @Idempotent} 注解当前没有属性，但保留参数是为了：
     *                   1. 符合AspectJ的语法规范
     *                   2. 如果将来注解添加属性，可以方便访问
     *                   3. 在切点表达式中引用参数名，实现注解实例的绑定
     */
    @Pointcut("@annotation(com.wzg.idempotency.annotation.Idempotent)")
    public void callAt(Idempotent idempotent) {
        // 切点方法体为空是正常的，这只是定义切点的位置
        // 参数 idempotent 的作用是：
        // 1. 在切点表达式中绑定注解实例（见 @Around 中的 "callAt(idempotent)"）
        // 2. 在通知方法中可以通过参数访问注解实例
        // 3. 虽然 @Idempotent 当前没有属性，但保留参数符合AspectJ规范
    }

    /**
     * 环绕通知：在方法执行前后进行幂等性处理
     * 
     * 这是切面的核心方法，当被 @Idempotent 注解的方法被调用时，会执行此方法
     * 
     * 处理流程：
     * 1. 验证方法返回值类型（不能是 void）
     * 2. 从方法参数中提取 payload（负载数据）
     * 3. 创建 IdempotencyHandler 来处理幂等性逻辑
     * 4. 调用 IdempotencyHandler.handle() 来执行实际的幂等性处理
     * 
     * @param pjp 连接点，包含方法调用的所有信息（方法、参数、目标对象等）
     * @param idempotent @Idempotent 注解实例
     * @return 方法执行结果（可能是缓存的结果，也可能是新执行的结果）
     * @throws Throwable 方法执行或幂等性处理过程中可能抛出的异常
     */
    /**
     * 环绕通知的切点表达式说明：
     * 
     * <h3>切点表达式解析：</h3>
     * <pre>{@code
     * callAt(idempotent) && execution(@com.wzg.idempotency.annotation.Idempotent * *.*(..))
     * }</pre>
     * 
     * <ul>
     *   <li><b>callAt(idempotent)：</b>引用上面定义的切点方法，{@code idempotent} 是参数名，
     *       用于绑定 {@code @Idempotent} 注解实例</li>
     *   <li><b>&&：</b>逻辑与，两个条件都要满足</li>
     *   <li><b>execution(...)：</b>匹配方法执行，确保是方法调用而不是字段访问等</li>
     * </ul>
     * 
     * <h3>argNames 参数说明：</h3>
     * <p>{@code argNames = "pjp,idempotent"} 指定了参数名，用于：
     * <ul>
     *   <li>AspectJ 将切点表达式中的 {@code idempotent} 绑定到方法参数</li>
     *   <li>确保参数顺序和类型匹配</li>
     *   <li>如果参数名与切点表达式中的变量名一致，可以省略 argNames</li>
     * </ul>
     * </p>
     * 
     * <h3>为什么需要 idempotent 参数？</h3>
     * <p>虽然当前 {@code @Idempotent} 注解没有属性，但保留参数的原因：
     * <ul>
     *   <li>如果将来注解添加属性（如 {@code timeout}、{@code key} 等），可以访问</li>
     *   <li>符合 AspectJ 的最佳实践</li>
     *   <li>切点表达式 {@code callAt(idempotent)} 需要这个参数来绑定注解实例</li>
     * </ul>
     * </p>
     */
    @Around(value = "callAt(idempotent) && execution(@com.wzg.idempotency.annotation.Idempotent * *.*(..))", 
            argNames = "pjp,idempotent")
    public Object around(ProceedingJoinPoint pjp, Idempotent idempotent) throws Throwable {
        // 获取被拦截的方法信息
        MethodSignature methodSignature = (MethodSignature) pjp.getSignature();
        Method method = methodSignature.getMethod();

        
        // 验证：幂等性只能应用于有返回值的方法
        // 原因：幂等性需要缓存执行结果，void 方法没有返回值可以缓存
        if (method.getReturnType().equals(void.class)) {
            throw new IdempotencyConfigurationException(
                    "The annotated method doesn't return anything. Unable to perform idempotency on void return type");
        }

        // 从方法参数中提取 payload（负载数据）或基于 SpEL 表达式生成原始键
        // payload 用于生成幂等性键，相同的 payload 会生成相同的键，从而保证幂等性
        JsonNode payload = null;

        // 优先：如果注解上配置了 SpEL 表达式，则使用表达式生成“原始键”，交给 BasePersistenceStore 做哈希
        if (idempotent != null && idempotent.keyExpression() != null && !idempotent.keyExpression().trim().isEmpty()) {
            String keyExpression = idempotent.keyExpression();
            LOG.debug("使用 SpEL 表达式生成幂等性键: {}", keyExpression);

            // 构造 SpEL 上下文：按参数名和 p0/p1 形式暴露方法参数
            StandardEvaluationContext context = new StandardEvaluationContext();
            Object[] args = pjp.getArgs();
            String[] paramNames = methodSignature.getParameterNames();
            for (int i = 0; i < args.length; i++) {
                // 通过参数名访问，例如 #request、#paymentId
                if (paramNames != null && i < paramNames.length && paramNames[i] != null) {
                    context.setVariable(paramNames[i], args[i]);
                }
                // 通过索引访问，例如 #p0、#p1
                context.setVariable("p" + i, args[i]);
            }

            ExpressionParser parser = new SpelExpressionParser();
            Expression expression = parser.parseExpression(keyExpression);
            Object keyValue = expression.getValue(context);
            if (keyValue == null) {
                LOG.warn("SpEL 表达式计算结果为 null，无法生成幂等性键: {}", keyExpression);
            } else {
                // 使用简单的 JsonNode 封装字符串键，后续由 BasePersistenceStore 统一处理
                payload = JsonConfig.get().getObjectMapper().valueToTree(keyValue.toString());
                LOG.debug("SpEL 表达式生成的原始键 payload: {}", payload);
            }
        }

        // 如果未使用 SpEL 或 SpEL 未能生成有效键，则回退到原有的 payload 提取逻辑
        if (payload == null) {
            payload = getPayload(pjp, method);
        }
        if (payload == null) {
            // 如果无法提取 payload，说明方法没有参数，或者没有使用 @IdempotencyKey 注解
            throw new IdempotencyConfigurationException(
                    "Unable to get payload from the method. Ensure there is at least one parameter or that you use @IdempotencyKey");
        }

        // 创建幂等性处理器
        // IdempotencyHandler 是幂等性模块的核心，负责：
        // 1. 根据 payload 生成幂等性键
        // 2. 检查持久化存储中是否已有该键的记录
        // 3. 如果有记录且未过期，直接返回缓存的结果
        // 4. 如果没有记录，执行方法并将结果存储到持久化层
        IdempotencyHandler idempotencyHandler = new IdempotencyHandler(
                () -> pjp.proceed(pjp.getArgs()),  // 实际要执行的方法（lambda 表达式）
                method.getReturnType(),              // 方法返回类型，用于反序列化缓存的结果
                method.getName(),                    // 方法名，用于生成唯一的幂等性键
                payload,                             // 负载数据，用于生成幂等性键
                executionContext,                    // 执行上下文（可选）
                persistenceStore,                    // 持久化存储，用于保存和检索幂等性记录
                idempotencyConfig);                  // 幂等性配置
        
        // 执行幂等性处理并返回结果
        // handle() 方法会：
        // - 检查是否已执行过（通过幂等性键）
        // - 如果已执行过，返回缓存结果
        // - 如果未执行过，执行方法并缓存结果
        return idempotencyHandler.handle();
    }

    /**
     * 从方法参数中提取 payload（负载数据）
     * 
     * 提取策略：
     * 1. 如果方法只有一个参数，直接使用该参数作为 payload
     * 2. 如果方法有多个参数，查找被 @IdempotencyKey 注解标记的参数
     * 3. 将参数转换为 JsonNode，以便后续生成幂等性键
     * 
     * 为什么需要 payload？
     * - payload 是生成幂等性键的基础数据
     * - 相同的 payload 会生成相同的幂等性键
     * - 幂等性键用于在持久化存储中查找是否已执行过相同的请求
     * 
     * 示例：
     * 1. 单参数：processOrder(OrderRequest request) -> 使用 request 作为 payload
     * 2. 多参数：processOrder(String userId, @IdempotencyKey OrderRequest request) -> 使用 request 作为 payload
     * 
     * @param pjp    连接点，包含方法调用的参数信息
     * @param method 被拦截的方法，包含参数注解信息
     * @return 提取的 payload，转换为 JsonNode 格式；如果无法提取则返回 null
     */
    private JsonNode getPayload(ProceedingJoinPoint pjp, Method method) {
        JsonNode payload = null;
        
        // 情况1：方法只有一个参数
        // 直接使用第一个（也是唯一的）参数作为 payload
        // 这是最常见的情况，例如：processOrder(OrderRequest request)
        if (pjp.getArgs().length == 1) {
            payload = JsonConfig.get().getObjectMapper().valueToTree(pjp.getArgs()[0]);
            LOG.debug("方法只有一个参数，使用该参数作为 payload: {}", payload);
        } else {
            // 情况2：方法有多个参数
            // 需要查找被 @IdempotencyKey 注解标记的参数
            // 例如：processOrder(String userId, @IdempotencyKey OrderRequest request, String other)
            // 会使用 request 作为 payload
            
            // 获取所有参数的注解信息
            // annotations 是一个二维数组：
            // - 第一维：参数索引（第几个参数）
            // - 第二维：该参数的所有注解
            Annotation[][] annotations = method.getParameterAnnotations();
            
            // 遍历所有参数，查找被 @IdempotencyKey 注解标记的参数
            for (int i = 0; i < annotations.length && payload == null; i++) {
                Annotation[] annotationsRow = annotations[i];
                // 遍历该参数的所有注解
                for (int j = 0; j < annotationsRow.length && payload == null; j++) {
                    // 如果找到 @IdempotencyKey 注解，使用该参数作为 payload
                    if (annotationsRow[j].annotationType().equals(IdempotencyKey.class)) {
                        payload = JsonConfig.get().getObjectMapper().valueToTree(pjp.getArgs()[i]);
                        LOG.debug("找到 @IdempotencyKey 注解的参数，使用该参数作为 payload: 参数索引={}, payload={}", i, payload);
                        break;  // 找到后立即退出循环
                    }
                }
            }
            
            // 如果没有找到 @IdempotencyKey 注解，payload 仍为 null
            // 这会导致 around() 方法抛出异常
//            if (payload == null) {
//                LOG.warn("方法有多个参数，但未找到被 @IdempotencyKey 注解标记的参数");
//            }
        }

        LOG.info("payload={}", payload);
        
        return payload;
    }
}
