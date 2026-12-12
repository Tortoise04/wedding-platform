-- ============================================================
-- 缘集 · 商家城市字段增量迁移（2026-12-12）
--
-- 用途：老库补 t_merchant.city / district / address 三列（门户按城市筛选、助手按城市匹配服务）。
-- 幂等：每列先查 information_schema 再 ALTER，可重复执行。
-- ============================================================
USE wedding;

SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_merchant' AND column_name = 'city') = 0,
    'ALTER TABLE t_merchant ADD COLUMN city VARCHAR(50) NULL COMMENT ''所在城市（如 厦门市）；门户按城市筛选、助手按城市匹配服务'' AFTER description',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_merchant' AND column_name = 'district') = 0,
    'ALTER TABLE t_merchant ADD COLUMN district VARCHAR(50) NULL COMMENT ''区 / 县（如 思明区）'' AFTER city',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = 'wedding' AND table_name = 't_merchant' AND column_name = 'address') = 0,
    'ALTER TABLE t_merchant ADD COLUMN address VARCHAR(200) NULL COMMENT ''详细地址（只展示到区，门牌不对外公开）'' AFTER district',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.statistics
      WHERE table_schema = 'wedding' AND table_name = 't_merchant' AND index_name = 'idx_city') = 0,
    'ALTER TABLE t_merchant ADD KEY idx_city (city)',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 演示数据补城市（只补空值，不覆盖已填）
UPDATE t_merchant SET city = '厦门市', district = '思明区', address = '思明区环岛东路 1 号'   WHERE id = 2   AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '思明区', address = '思明区环岛东路 12 号'  WHERE id = 101 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '湖里区', address = '湖里区金钟路 8 号'      WHERE id = 102 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '集美区', address = '集美区杏林湾路 66 号'   WHERE id = 103 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '思明区', address = '思明区湖滨南路 20 号'    WHERE id = 104 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '翔安区', address = '翔安区翔安大道 9 号'     WHERE id = 105 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '湖里区', address = '湖里区仙岳路 18 号'      WHERE id = 106 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '集美区', address = '集美区银江路 5 号'       WHERE id = 107 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '思明区', address = '思明区中山路 33 号'      WHERE id = 108 AND city IS NULL;
UPDATE t_merchant SET city = '厦门市', district = '同安区', address = '同安区环城北路 7 号'     WHERE id = 109 AND city IS NULL;
