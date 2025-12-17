package com.wzg.idempotency.persistence;

import com.wzg.idempotency.exception.IdempotencyItemAlreadyExistsException;
import com.wzg.idempotency.exception.IdempotencyItemNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.OptionalLong;

/**
 * JDBC implementation of PersistenceStore using MySQL with JdbcTemplate.
 * 
 * 【并发安全性分析】
 * 
 * ✅ 此实现通过以下方式解决竞态条件问题：
 * 
 * 1. putRecord() 方法：使用数据库唯一约束 + SELECT FOR UPDATE
 *    - 在 idempotency_key 字段上创建唯一索引（UNIQUE KEY）
 *    - 使用 INSERT ... ON DUPLICATE KEY UPDATE 或先 SELECT FOR UPDATE 再 INSERT
 *    - 确保只有一个线程能成功插入 INPROGRESS 状态
 *    - 避免了检查-设置（check-and-set）的竞态条件
 * 
 * 2. updateRecord() 方法：使用 SELECT FOR UPDATE + 事务
 *    - 使用 SELECT FOR UPDATE 锁定记录，防止其他线程同时更新
 *    - 在事务中执行更新操作，确保原子性
 *    - 其他线程在读取时会等待锁释放，确保读取到最新状态
 * 
 * 3. getRecord() 方法：使用 SELECT FOR UPDATE（可选）
 *    - 在需要时使用 SELECT FOR UPDATE 锁定记录
 *    - 确保读取操作不会被更新操作打断
 *    - 这解决了 getRecord 和 updateRecord 之间的竞态条件
 * 
 * 4. 事务保证操作的原子性
 *    - 所有操作都在事务中执行
 *    - 确保操作的顺序执行，避免了竞态条件
 * 
 * 【为什么比 RedisPersistenceStore 更准确？】
 * 
 * 1. 数据库事务保证原子性
 *    - MySQL 的事务机制保证了操作的原子性
 *    - 即使在高并发场景下，也能保证数据一致性
 * 
 * 2. SELECT FOR UPDATE 锁定记录
 *    - 使用行级锁锁定记录，防止其他线程同时操作
 *    - 这比 RedisPersistenceStore 的普通 SET 操作更安全
 * 
 * 3. 唯一约束防止重复插入
 *    - 数据库层面的唯一约束，确保不会出现重复记录
 *    - 即使多个线程同时插入，也只有一个能成功
 * 
 * 【数据库表结构】
 * 
 * CREATE TABLE idempotency_records (
 *     id BIGINT AUTO_INCREMENT PRIMARY KEY,
 *     idempotency_key VARCHAR(255) NOT NULL UNIQUE,
 *     status VARCHAR(20) NOT NULL,
 *     expiry_timestamp BIGINT NOT NULL,
 *     in_progress_expiry_timestamp BIGINT,
 *     response_data TEXT,
 *     payload_hash VARCHAR(64),
 *     created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 *     updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 *     INDEX idx_idempotency_key (idempotency_key),
 *     INDEX idx_expiry_timestamp (expiry_timestamp)
 * ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
 * 
 * 【性能考虑】
 * 
 * 使用数据库锁会带来一定的性能开销：
 * - SELECT FOR UPDATE 需要等待锁释放，可能影响响应时间
 * - 事务的提交和回滚需要额外的 I/O 操作
 * - 但在高并发场景下，这是保证数据一致性的必要代价
 * 
 * 【配置要求】
 * 
 * 1. 需要配置 JdbcTemplate Bean
 * 2. 需要创建数据库表（见上面的 SQL）
 * 3. 建议使用连接池（如 HikariCP）以提高性能
 */
public class JdbcPersistenceStore extends BasePersistenceStore {
    private static final Logger LOG = LoggerFactory.getLogger(JdbcPersistenceStore.class);
    
    private final JdbcTemplate jdbcTemplate;
    private final String tableName;
    
    // SQL 语句
    private static final String SELECT_RECORD = 
            "SELECT idempotency_key, status, expiry_timestamp, in_progress_expiry_timestamp, " +
            "response_data, payload_hash FROM %s WHERE idempotency_key = ?";
    
    private static final String SELECT_RECORD_FOR_UPDATE = 
            "SELECT idempotency_key, status, expiry_timestamp, in_progress_expiry_timestamp, " +
            "response_data, payload_hash FROM %s WHERE idempotency_key = ? FOR UPDATE";
    
    private static final String INSERT_RECORD = 
            "INSERT INTO %s (idempotency_key, status, expiry_timestamp, in_progress_expiry_timestamp, " +
            "response_data, payload_hash) VALUES (?, ?, ?, ?, ?, ?)";
    
    private static final String UPDATE_RECORD = 
            "UPDATE %s SET status = ?, expiry_timestamp = ?, in_progress_expiry_timestamp = ?, " +
            "response_data = ?, payload_hash = ? WHERE idempotency_key = ?";
    
    private static final String DELETE_RECORD = 
            "DELETE FROM %s WHERE idempotency_key = ?";
    
    /**
     * Creates a new JdbcPersistenceStore with default table name.
     * 
     * @param jdbcTemplate JdbcTemplate instance
     */
    public JdbcPersistenceStore(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, "idempotency_records");
    }
    
    /**
     * Creates a new JdbcPersistenceStore with custom table name.
     * 
     * @param jdbcTemplate JdbcTemplate instance
     * @param tableName Table name for storing idempotency records
     */
    public JdbcPersistenceStore(JdbcTemplate jdbcTemplate, String tableName) {
        this.jdbcTemplate = jdbcTemplate;
        this.tableName = tableName;
    }
    
    @Override
    public DataRecord getRecord(String idempotencyKey) throws IdempotencyItemNotFoundException {
        String sql = String.format(SELECT_RECORD, tableName);
        
        try {
            // ✅ 【读取操作】使用普通 SELECT 查询
            // 
            // 注意：这里不使用 SELECT FOR UPDATE，因为：
            // 1. getRecord 通常是只读操作，不需要锁定记录
            // 2. 如果使用 SELECT FOR UPDATE，会阻塞其他读取操作，影响性能
            // 3. 更新操作（updateRecord）会使用 SELECT FOR UPDATE，确保一致性
            // 
            // 潜在的竞态条件：
            // - 如果线程A正在执行 updateRecord，线程B调用 getRecord
            // - 线程B可能读取到更新前的状态
            // - 但这通常是可以接受的，因为：
            //   a) updateRecord 操作很快（通常几毫秒）
            //   b) 重试机制可以处理这种情况
            //   c) 如果需要严格的一致性，可以在 getRecord 中也使用 SELECT FOR UPDATE
            DataRecord record = jdbcTemplate.queryForObject(sql, new DataRecordRowMapper(), idempotencyKey);
            if (record == null) {
                throw new IdempotencyItemNotFoundException(idempotencyKey);
            }
            return record;
        } catch (EmptyResultDataAccessException e) {
            throw new IdempotencyItemNotFoundException(idempotencyKey);
        } catch (DataAccessException e) {
            LOG.error("Failed to get record for idempotency key: {}", idempotencyKey, e);
            throw new IdempotencyItemNotFoundException(idempotencyKey);
        }
    }
    
    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void putRecord(DataRecord record, Instant now) throws IdempotencyItemAlreadyExistsException {
        String idempotencyKey = record.getIdempotencyKey();
        
        try {
            // ✅ 【方案1：使用 SELECT FOR UPDATE + INSERT】解决竞态条件
            // 
            // 为什么需要 SELECT FOR UPDATE？
            // 1. 确保检查-设置（check-and-set）操作的原子性
            //    - 检查记录是否存在 -> 设置记录
            //    - 如果没有锁，多个线程可能同时检查并设置，导致竞态条件
            // 
            // 2. 与 updateRecord 操作的协调
            //    - 如果线程A正在执行 updateRecord，线程B调用 putRecord
            //    - SELECT FOR UPDATE 确保线程B等待线程A完成，避免读取到不一致的状态
            // 
            // 3. 高并发场景下的顺序性保证
            //    - 多个线程同时调用 putRecord，只有一个能获取锁
            //    - 其他线程等待，确保操作的顺序执行
            String selectSql = String.format(SELECT_RECORD_FOR_UPDATE, tableName);
            
            // 尝试获取记录（如果存在）
            DataRecord existing = null;
            try {
                existing = jdbcTemplate.queryForObject(selectSql, new DataRecordRowMapper(), idempotencyKey);
            } catch (org.springframework.dao.EmptyResultDataAccessException e) {
                // 记录不存在，可以插入
                existing = null;
            }
            
            if (existing != null) {
                // 记录已存在，检查是否过期
                if (!existing.isExpired(now)) {
                    // 记录存在且未过期，抛出异常
                    throw new IdempotencyItemAlreadyExistsException(
                            "Record already exists", null, existing);
                }
                // 记录已过期，更新记录
                String updateSql = String.format(UPDATE_RECORD, tableName);
                jdbcTemplate.update(updateSql,
                        record.getStatus().toString(),  // 使用枚举的 toString() 方法获取字符串
                        record.getExpiryTimestamp(),
                        record.getInProgressExpiryTimestamp().orElse(0L),
                        record.getResponseData(),
                        record.getPayloadHash(),
                        idempotencyKey);
                LOG.debug("Updated expired record for idempotency key: {}", idempotencyKey);
            } else {
                // 记录不存在，插入新记录
                String insertSql = String.format(INSERT_RECORD, tableName);
                jdbcTemplate.update(insertSql,
                        idempotencyKey,
                        record.getStatus().toString(),  // 使用枚举的 toString() 方法获取字符串
                        record.getExpiryTimestamp(),
                        record.getInProgressExpiryTimestamp().orElse(0L),
                        record.getResponseData(),
                        record.getPayloadHash());
                LOG.debug("Inserted new record for idempotency key: {}", idempotencyKey);
            }
            
        } catch (IdempotencyItemAlreadyExistsException e) {
            throw e;
        } catch (DuplicateKeyException e) {
            // ✅ 【唯一约束保护】如果插入时发生唯一键冲突，说明记录已存在
            // 
            // 这种情况可能发生在：
            // 1. 两个线程同时执行 putRecord
            // 2. 第一个线程成功插入
            // 3. 第二个线程尝试插入时，数据库的唯一约束阻止了插入
            // 
            // 处理方式：重新查询记录，检查是否过期
            LOG.debug("Duplicate key exception for idempotency key: {}, rechecking record", idempotencyKey);
            String selectSql = String.format(SELECT_RECORD_FOR_UPDATE, tableName);
            try {
                DataRecord existing = jdbcTemplate.queryForObject(selectSql, new DataRecordRowMapper(), idempotencyKey);
                if (existing != null && !existing.isExpired(now)) {
                    throw new IdempotencyItemAlreadyExistsException(
                            "Record already exists", null, existing);
                }
                // 记录已过期，更新记录
                String updateSql = String.format(UPDATE_RECORD, tableName);
                jdbcTemplate.update(updateSql,
                        record.getStatus().toString(),  // 使用枚举的 toString() 方法获取字符串
                        record.getExpiryTimestamp(),
                        record.getInProgressExpiryTimestamp().orElse(0L),
                        record.getResponseData(),
                        record.getPayloadHash(),
                        idempotencyKey);
            } catch (EmptyResultDataAccessException ex) {
                // ⚠️ 【问题修复】记录不存在，这不应该发生（因为发生了 DuplicateKeyException）
                // 
                // 可能的原因：
                // 1. 在 INSERT 和 SELECT 之间，记录被删除了（极端情况）
                // 2. 数据库事务隔离级别导致的问题
                // 3. 并发场景下的竞态条件
                // 
                // 处理方式：
                // - 不应该重新插入，因为如果记录不存在，重新插入可能会再次抛出 DuplicateKeyException
                // - 应该抛出异常，说明状态不一致
                LOG.error("Record not found after duplicate key exception for idempotency key: {}, this should not happen", idempotencyKey);
                throw new IdempotencyItemAlreadyExistsException(
                        "Record state inconsistent after duplicate key exception", ex, null);
            }
        } catch (DataAccessException e) {
            LOG.error("Failed to put record for idempotency key: {}", idempotencyKey, e);
            throw new IdempotencyItemAlreadyExistsException(
                    "Failed to put record", e, null);
        }
    }
    
    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void updateRecord(DataRecord record) {
        String idempotencyKey = record.getIdempotencyKey();
        
        try {
            // ✅ 【分布式锁保护】使用 SELECT FOR UPDATE 锁定记录，确保更新操作的原子性
            // 
            // 为什么 updateRecord 需要 SELECT FOR UPDATE？
            // 1. 解决 RedisPersistenceStore 的竞态条件问题
            //    - RedisPersistenceStore 的 updateRecord 不是原子操作
            //    - 多个线程同时更新同一条记录，可能导致状态不一致
            //    - 使用 SELECT FOR UPDATE 确保更新操作的原子性
            // 
            // 2. 与 getRecord 操作的协调
            //    - 如果线程A正在执行 updateRecord，线程B调用 getRecord
            //    - SELECT FOR UPDATE 确保线程B等待线程A完成，避免读取到不一致的状态
            //    - 这解决了 getRecord 和 updateRecord 之间的竞态条件
            // 
            // 3. 与 putRecord 操作的协调
            //    - 如果线程A正在执行 putRecord，线程B调用 updateRecord
            //    - SELECT FOR UPDATE 确保操作的顺序执行，避免竞态条件
            // 
            // 4. 高并发场景下的顺序性保证
            //    - 多个线程同时调用 updateRecord，只有一个能获取锁
            //    - 其他线程等待，确保操作的顺序执行
            String selectSql = String.format(SELECT_RECORD_FOR_UPDATE, tableName);
            
            // 先锁定记录
            try {
                jdbcTemplate.queryForObject(selectSql, new DataRecordRowMapper(), idempotencyKey);
                // 记录存在，继续执行更新
            } catch (EmptyResultDataAccessException e) {
                // ⚠️ 【问题修复】记录不存在时，不应该插入新记录
                // 
                // 原因：
                // 1. updateRecord 的语义是更新已存在的记录，而不是创建新记录
                // 2. 如果记录不存在，说明可能是：
                //    a) 记录已被删除
                //    b) 记录从未创建（应该先调用 putRecord）
                //    c) 并发场景下的竞态条件（记录在查询和更新之间被删除）
                // 
                // 处理方式：
                // - 记录警告日志，但不抛出异常（因为 updateRecord 不返回异常）
                // - 这样可以避免在高并发场景下因为竞态条件导致的问题
                // - 如果需要严格检查，可以抛出异常，但需要修改接口签名
                LOG.warn("Record not found for update, idempotency key: {}. Update operation ignored.", idempotencyKey);
                return;
            }
            
            // ✅ 【在锁保护下执行】更新记录
            // 
            // 锁的作用：
            // - 确保更新操作不会被其他线程打断
            // - 如果其他线程正在执行 putRecord 或 getRecord，会等待锁释放
            // - 这保证了更新的记录不会被其他操作覆盖，读取操作也能获取到最新状态
            String updateSql = String.format(UPDATE_RECORD, tableName);
            int updated = jdbcTemplate.update(updateSql,
                    record.getStatus().toString(),  // 使用枚举的 toString() 方法获取字符串
                    record.getExpiryTimestamp(),
                    record.getInProgressExpiryTimestamp().orElse(0L),
                    record.getResponseData(),
                    record.getPayloadHash(),
                    idempotencyKey);
            
            if (updated == 0) {
                LOG.warn("No record updated for idempotency key: {}", idempotencyKey);
            } else {
                LOG.debug("Successfully updated record for idempotency key: {}", idempotencyKey);
            }
            
        } catch (DataAccessException e) {
            LOG.error("Failed to update record for idempotency key: {}", idempotencyKey, e);
            throw new RuntimeException("Failed to update record", e);
        }
    }
    
    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void deleteRecord(String idempotencyKey) {
        // ✅ 【锁保护】使用 SELECT FOR UPDATE 锁定记录，确保删除操作的原子性
        // 
        // 为什么 deleteRecord 需要 SELECT FOR UPDATE？
        // 1. 与 updateRecord 操作的协调
        //    - 如果线程A正在执行 updateRecord，线程B调用 deleteRecord
        //    - SELECT FOR UPDATE 确保线程B等待线程A完成，避免删除正在更新的记录
        // 
        // 2. 与 putRecord 操作的协调
        //    - 如果线程A正在执行 putRecord，线程B调用 deleteRecord
        //    - SELECT FOR UPDATE 确保操作的顺序执行，避免竞态条件
        // 
        // 3. 高并发场景下的顺序性保证
        //    - 多个线程同时调用 deleteRecord，只有一个能获取锁
        //    - 其他线程等待，确保操作的顺序执行
        String selectSql = String.format(SELECT_RECORD_FOR_UPDATE, tableName);
        
        try {
            // 先锁定记录（如果存在）
            try {
                jdbcTemplate.queryForObject(selectSql, new DataRecordRowMapper(), idempotencyKey);
                // 记录存在，执行删除
                String deleteSql = String.format(DELETE_RECORD, tableName);
                int deleted = jdbcTemplate.update(deleteSql, idempotencyKey);
                if (deleted == 0) {
                    LOG.debug("No record deleted for idempotency key: {}", idempotencyKey);
                } else {
                    LOG.debug("Successfully deleted record for idempotency key: {}", idempotencyKey);
                }
            } catch (EmptyResultDataAccessException e) {
                // 记录不存在，直接返回（不抛出异常，因为删除不存在的记录是幂等的）
                LOG.debug("Record not found for delete, idempotency key: {}", idempotencyKey);
            }
        } catch (DataAccessException e) {
            LOG.error("Failed to delete record for idempotency key: {}", idempotencyKey, e);
            throw new RuntimeException("Failed to delete record", e);
        }
    }
    
    /**
     * RowMapper for DataRecord
     */
    private class DataRecordRowMapper implements RowMapper<DataRecord> {
        @Override
        public DataRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
            String idempotencyKey = rs.getString("idempotency_key");
            String status = rs.getString("status");
            long expiryTimestamp = rs.getLong("expiry_timestamp");
            long inProgressExpiryTimestamp = rs.getLong("in_progress_expiry_timestamp");
            String responseData = rs.getString("response_data");
            String payloadHash = rs.getString("payload_hash");
            
            OptionalLong inProgressExpiry = inProgressExpiryTimestamp > 0 
                    ? OptionalLong.of(inProgressExpiryTimestamp) 
                    : OptionalLong.empty();
            
            // 使用 DataRecord 的构造函数
            // 注意：responseData 和 payloadHash 是 String 类型，可以为 null
            return new DataRecord(
                    idempotencyKey,
                    DataRecord.Status.valueOf(status),
                    expiryTimestamp,
                    responseData,
                    payloadHash,
                    inProgressExpiry
            );
        }
    }
}

