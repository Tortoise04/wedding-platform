-- ============================================================
-- 缘集 · 会话摘要 + 轨迹持久化 增量迁移（2026-12-13）
--
-- 用途：老库补 t_agent_conversation 的摘要三列、t_agent_tool_log 的消息 id 与轨迹列。
-- 幂等：每列先查 information_schema 再 ALTER，可重复执行；不 DROP、不动已有数据。
-- 执行：mysql -u root -p --default-character-set=utf8mb4 --database=wedding \
--         -e "source sql/migrate_agent_memory_trace_20261213.sql"
-- ============================================================
USE wedding;

SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_conversation' AND column_name = 'summary') = 0,
    'ALTER TABLE t_agent_conversation ADD COLUMN summary TEXT NULL COMMENT ''会话摘要（跨会话记忆，由模型生成）'' AFTER title',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_conversation' AND column_name = 'summary_at') = 0,
    'ALTER TABLE t_agent_conversation ADD COLUMN summary_at DATETIME NULL COMMENT ''摘要生成时间'' AFTER summary',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_conversation' AND column_name = 'summary_message_count') = 0,
    'ALTER TABLE t_agent_conversation ADD COLUMN summary_message_count INT NULL COMMENT ''生成摘要时的消息条数（水位）'' AFTER summary_at',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_tool_log' AND column_name = 'message_id') = 0,
    'ALTER TABLE t_agent_tool_log ADD COLUMN message_id BIGINT NULL COMMENT ''关联的助手消息 id'' AFTER conversation_id',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_tool_log' AND column_name = 'trace_json') = 0,
    'ALTER TABLE t_agent_tool_log ADD COLUMN trace_json LONGTEXT NULL COMMENT ''完整执行轨迹（JSON）'' AFTER result_digest',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
