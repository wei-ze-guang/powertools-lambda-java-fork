# 请你分析 该项目的 @powertools-idempotency-spring  这个模块，他在什么时候下会重试，重试和这个持久化存储时间的参数的关系，还有就是如果只重试一下，但是有幂等请求，但是请求正在进行中，会怎么样，还有就是这个幂等性注解的那个表达式如何使用，请你在该模块中增加单元测试，写完你告诉我你写在了哪个，你需要在单元测试代码和源码中增加中文注释

# 请你检查powertools-idempotency-spring/src/test/java/com/wzg/idempotency/RedissonPersistenceStoreStressTest.java和 powertools-idempotency-spring/src/test/java/com/wzg/idempotency/persistence/JdbcPersistenceStoreTest.java ，以redissonPersistenceStore为基准，检查一下这个jdbc 持久化的类，还有哪些没处理的漏洞，请你先检查，告诉我，如果有问题请你先指出不要先写

# 请你直接 说一下他这个幂等性的注解还有那个幂等性key注解，我们引入这个包以后怎么使用，能够如何使用，请你写一个测试样例在单元测试中，你要直接使用，就像我们平时引入他一样，而不是变样