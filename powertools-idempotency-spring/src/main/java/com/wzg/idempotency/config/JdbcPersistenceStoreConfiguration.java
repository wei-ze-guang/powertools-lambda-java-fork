package com.wzg.idempotency.config;

import com.wzg.idempotency.persistence.JdbcPersistenceStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * JDBC 持久化存储自动配置类
 * 
 * 当满足以下条件时自动配置 JdbcPersistenceStore：
 * 1. 存在 DataSource Bean
 * 2. 存在 JdbcTemplate Bean（或可以通过 DataSource 创建）
 * 3. 配置了 idempotency.store-type=JDBC
 */
@Configuration
@ConditionalOnClass({JdbcTemplate.class, DataSource.class, JdbcPersistenceStore.class})
@ConditionalOnProperty(name = "idempotency.store-type", havingValue = "JDBC", matchIfMissing = false)
public class JdbcPersistenceStoreConfiguration {

    /**
     * 创建 JdbcTemplate Bean（如果宿主应用提供了 DataSource 但没有提供 JdbcTemplate）
     */
    @Bean
    @ConditionalOnMissingBean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    /**
     * 创建 JdbcPersistenceStore Bean
     */
    @Bean
    @ConditionalOnMissingBean
    public JdbcPersistenceStore jdbcPersistenceStore(JdbcTemplate jdbcTemplate, 
                                                       IdempotencyProperties properties) {
        // 从配置中获取表名，如果没有配置则使用默认值
        String tableName = properties.getJdbc() != null && properties.getJdbc().getTableName() != null
                ? properties.getJdbc().getTableName()
                : "idempotency_records";
        
        return new JdbcPersistenceStore(jdbcTemplate, tableName);
    }
}
