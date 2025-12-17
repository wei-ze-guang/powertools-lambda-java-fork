-- 幂等性记录表结构
-- 用于 JdbcPersistenceStore 测试

CREATE DATABASE IF NOT EXISTS test_idempotency;

USE test_idempotency;

CREATE TABLE IF NOT EXISTS idempotency_records (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    status VARCHAR(20) NOT NULL,
    expiry_timestamp BIGINT NOT NULL,
    in_progress_expiry_timestamp BIGINT,
    response_data TEXT,
    payload_hash VARCHAR(64),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_idempotency_key (idempotency_key),
    INDEX idx_expiry_timestamp (expiry_timestamp)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

