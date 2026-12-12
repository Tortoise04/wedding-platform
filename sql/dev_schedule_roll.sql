-- ============================================================
-- 缘集 · 档期批量补排（幂等，可重复执行）
--
-- 规则（与 2026-10-29 那一轮补档期口径一致）：
--   在架（shelf_status=1）且审核通过（audit_status='APPROVED'）的服务
--   × 每个周五 / 周六 / 周日
--   × 整天（slot='整天'）
--
-- 为什么不用应用接口：档期是运营动作，不是业务流程；一次几百上千行，
-- 走接口要按服务循环调用。这里直接落库，靠唯一键 uk_service_date_slot
-- (service_id, schedule_date, slot) 去重，重复执行只会跳过已有行。
--
-- 用法（新库 / 老库都能跑）：
--   mysql -u root -p --default-character-set=utf8mb4 --database=wedding \
--         -e "source sql/dev_schedule_roll.sql"
--
-- 排到什么时候：改下面的 @until 即可。默认排到 2027-06-30 —— 答辩在 2027-04，
-- 留两个月余量，避免"演示当天可预约日期全是空的"。
-- ⚠️ 不排工作日：工作日的档期属于商家自填的"特殊情况"，批量脚本不该替商家做决定。
-- ============================================================
USE wedding;

SET @start = CURDATE() + INTERVAL 1 DAY;   -- 从明天起，今天已过的时间不该再放出来
SET @until = '2027-06-30';

-- 逐日生成日历（递归 CTE，MySQL 8.0 支持），只留周五(6)/周六(7)/周日(1)
INSERT IGNORE INTO t_service_schedule (service_id, schedule_date, status, slot, venue, created_at)
WITH RECURSIVE cal (d) AS (
    SELECT @start
    UNION ALL
    SELECT d + INTERVAL 1 DAY FROM cal WHERE d < @until
)
SELECT s.id,
       c.d,
       1,                                   -- status = 1 可预约
       '整天',                                -- 与既有档期同一口径
       NULL,                                -- venue 选填
       NOW()                                -- created_at 由应用生成，脚本显式补
FROM t_service s
JOIN cal c
WHERE DAYOFWEEK(c.d) IN (1, 6, 7)
  AND s.audit_status = 'APPROVED'
  AND s.shelf_status = 1;

-- 回读：确认覆盖范围与行数（脚本可重复执行，此查询用于核对，不改数据）
SELECT COUNT(*)                           AS schedule_rows,
       COUNT(DISTINCT service_id)         AS covered_services,
       MIN(schedule_date)                 AS first_date,
       MAX(schedule_date)                 AS last_date
FROM t_service_schedule
WHERE status = 1;
