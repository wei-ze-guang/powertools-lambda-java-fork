package com.wzg.idempotency;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot 应用启动类
 */
@SpringBootApplication(
    // 排除 Redisson 自动配置（可选）
    // 如果项目中需要使用 Redisson，可以注释掉这个排除配置
    // exclude = {
    //     org.redisson.spring.starter.RedissonAutoConfiguration.class,
    //     org.redisson.spring.starter.RedissonAutoConfigurationV2.class
    // }
)
public class ApplicationStart {

    public static void main(String[] args) {
        SpringApplication.run(ApplicationStart.class, args);
    }
}
