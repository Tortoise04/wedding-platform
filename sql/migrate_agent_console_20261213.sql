-- ============================================================
-- 缘集 · 小缘监控台 增量迁移（2026-12-13）
--
-- 用途：t_agent_tool_log 补 total_tokens / model 两列，供监控台统计与筛选。
-- 幂等：逐列 information_schema 守卫；不 DROP、不动已有数据。
-- ============================================================
USE wedding;

SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_tool_log' AND column_name = 'total_tokens') = 0,
    'ALTER TABLE t_agent_tool_log ADD COLUMN total_tokens INT NULL COMMENT ''token 总量（模型 usage）'' AFTER latency_ms',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_agent_tool_log' AND column_name = 'model') = 0,
    'ALTER TABLE t_agent_tool_log ADD COLUMN model VARCHAR(50) NULL COMMENT ''本次使用的模型'' AFTER total_tokens',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
