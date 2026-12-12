-- ============================================================
-- 缘集 · 智能助手域增量迁移（2026-12-12）
--
-- 用途：给**已经建过库**的老环境补 t_agent_* 七张表；新建库直接用 schema.sql，不必跑本脚本。
-- 幂等：CREATE TABLE IF NOT EXISTS，可重复执行；不 DROP、不改已有表。
-- 执行：mysql -u root -p --default-character-set=utf8mb4 --database=wedding \
--         -e "source sql/migrate_agent_20261212.sql"
--
-- 注：本文件由 sql/agent_tables.sql 生成，改表结构请先改那份再重新生成，避免两份定义漂移。
-- ============================================================
USE wedding;

-- =============================================================================
--  五、智能助手域（「小缘」Agent，2026-12-12 新增）
--     依据：《缘集_小缘助手_设计草案》v0.2 §10
--     说明：RAG 切片与溯源、评价小结、会话与消息、婚礼方案、规则知识库、工具调用审计
-- =============================================================================

-- -----------------------------------------------------------------------------
--  19. t_agent_chunk  RAG 切片表
--     一条切片 = 一段可被检索、可被引用的最小文本单元
--     溯源三件套：source_type + source_id + source_field（+ char_start/char_end）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_chunk (
    id             BIGINT       NOT NULL AUTO_INCREMENT           COMMENT '主键',
    source_type    VARCHAR(20)  NOT NULL                          COMMENT '来源类型：SERVICE/EVALUATION/CASE/MERCHANT/ARTICLE/ANNOUNCEMENT/KB',
    source_id      BIGINT       NOT NULL                          COMMENT '来源表主键（服务/评价/案例/... 的 id）',
    source_field   VARCHAR(30)  NOT NULL                          COMMENT '来源字段：name/description/content/title',
    chunk_index    INT          NOT NULL DEFAULT 0                COMMENT '同一来源同一字段内的切片序号（从 0 起）',
    content        TEXT         NOT NULL                          COMMENT '切片正文',
    char_start     INT          NOT NULL DEFAULT 0                COMMENT '在来源字段文本中的起始字符位置',
    char_end       INT          NOT NULL DEFAULT 0                COMMENT '结束字符位置（左闭右开）',
    embedding      LONGTEXT         NULL                          COMMENT '向量（JSON 数组）；无 embedding 时为空，检索退化为关键词',
    snapshot_title VARCHAR(200)     NULL                          COMMENT '生成时的标题快照（源记录删除后引用仍可读）',
    dirty          TINYINT      NOT NULL DEFAULT 0                COMMENT '1 = 源数据已变、等待重建',
    created_at     DATETIME     NOT NULL                          COMMENT '创建时间（由应用生成，见 6.5 节）',
    updated_at     DATETIME         NULL                          COMMENT '最近修改时间（由应用生成）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_source_chunk (source_type, source_id, source_field, chunk_index) COMMENT '同一来源同一字段的切片唯一，重建时可覆盖',
    KEY idx_source (source_type, source_id)                       COMMENT '按来源反查全部切片',
    KEY idx_dirty (dirty)                                         COMMENT '定时任务扫待重建'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手 RAG 切片表';

-- -----------------------------------------------------------------------------
--  20. t_agent_summary  评价小结表（按版本留存，可回溯"当时基于多少条评价"）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_summary (
    id           BIGINT       NOT NULL AUTO_INCREMENT             COMMENT '主键',
    target_type  VARCHAR(20)  NOT NULL                            COMMENT '小结对象类型：SERVICE（首版只做服务）',
    target_id    BIGINT       NOT NULL                            COMMENT '对象主键（如 service_id）',
    version      INT          NOT NULL DEFAULT 1                  COMMENT '版本号，每次重算 +1',
    review_count INT          NOT NULL DEFAULT 0                  COMMENT '生成本版时纳入的已过审评价条数（水位）',
    summary      TEXT         NOT NULL                            COMMENT '小结正文（给用户看的一段话）',
    highlights   LONGTEXT         NULL                            COMMENT '优点/亮点（JSON 数组）',
    risks        LONGTEXT         NULL                            COMMENT '缺点/风险/适用提醒（JSON 数组）',
    model        VARCHAR(50)      NULL                            COMMENT '生成所用模型标识',
    generated_at DATETIME     NOT NULL                            COMMENT '生成时间',
    created_at   DATETIME     NOT NULL                            COMMENT '创建时间（由应用生成）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_target_version (target_type, target_id, version) COMMENT '同一对象同一版本唯一',
    KEY idx_target (target_type, target_id, version)               COMMENT '取最新版本'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手评价小结表';

-- -----------------------------------------------------------------------------
--  21. t_agent_conversation  助手会话表
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_conversation (
    id         BIGINT       NOT NULL AUTO_INCREMENT               COMMENT '主键',
    user_id    BIGINT       NOT NULL                              COMMENT '会话归属账号（t_user.id）',
    role_scope VARCHAR(20)  NOT NULL                              COMMENT '会话所在端：USER/MERCHANT/ADMIN（决定可用工具）',
    title      VARCHAR(100)     NULL                              COMMENT '会话标题（取首条用户消息前 20 字）',
    created_at DATETIME     NOT NULL                              COMMENT '创建时间（由应用生成）',
    updated_at DATETIME         NULL                              COMMENT '最近活跃时间（由应用生成）',
    PRIMARY KEY (id),
    KEY idx_user (user_id, updated_at)                            COMMENT '我的会话列表'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手会话表';

-- -----------------------------------------------------------------------------
--  22. t_agent_message  助手消息表（含引用与工具调用留痕）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_message (
    id              BIGINT       NOT NULL AUTO_INCREMENT          COMMENT '主键',
    conversation_id BIGINT       NOT NULL                         COMMENT '所属会话',
    role            VARCHAR(20)  NOT NULL                         COMMENT '消息角色：user/assistant/tool',
    content         TEXT         NOT NULL                         COMMENT '消息正文',
    citations       LONGTEXT         NULL                         COMMENT '引用列表（JSON：chunkId/sourceType/sourceId/snippet），仅 assistant',
    tool_calls      LONGTEXT         NULL                         COMMENT '本轮工具调用记录（JSON）',
    tokens          INT              NULL                         COMMENT '本消息 token 用量（估算）',
    created_at      DATETIME     NOT NULL                         COMMENT '创建时间（由应用生成）',
    PRIMARY KEY (id),
    KEY idx_conversation (conversation_id, id)                    COMMENT '按会话顺序取消息'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手消息表';

-- -----------------------------------------------------------------------------
--  23. t_agent_plan  婚礼方案表（槽位 + 预算 + 选品 + 时间线，可续填）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_plan (
    id         BIGINT       NOT NULL AUTO_INCREMENT               COMMENT '主键',
    user_id    BIGINT       NOT NULL                              COMMENT '方案归属用户',
    title      VARCHAR(100)     NULL                              COMMENT '方案标题（如"2027-05-20 森系婚礼方案"）',
    slots      LONGTEXT         NULL                              COMMENT '已收集的槽位（JSON：婚期/人数/预算/风格/禁忌…）',
    budget     LONGTEXT         NULL                              COMMENT '预算分配（JSON：类目→金额）',
    items      LONGTEXT         NULL                              COMMENT '选品清单（JSON：serviceId/价格/可约日期）',
    timeline   LONGTEXT         NULL                              COMMENT '时间线（JSON：阶段→事项→关联服务）',
    questions  LONGTEXT         NULL                              COMMENT '待商家确认的问题清单（JSON）',
    status     VARCHAR(20)  NOT NULL DEFAULT 'DRAFT'              COMMENT 'DRAFT 草稿 / CONFIRMED 已确认 / ABANDONED 已放弃',
    version    INT          NOT NULL DEFAULT 1                    COMMENT '版本号，每次重生成 +1',
    created_at DATETIME     NOT NULL                              COMMENT '创建时间（由应用生成）',
    updated_at DATETIME         NULL                              COMMENT '最近修改时间（由应用生成）',
    PRIMARY KEY (id),
    KEY idx_user (user_id, updated_at)                            COMMENT '我的方案列表'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手婚礼方案表';

-- -----------------------------------------------------------------------------
--  24. t_agent_kb  平台规则知识库（问答的事实来源，人工维护，不让模型编）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_kb (
    id         BIGINT       NOT NULL AUTO_INCREMENT               COMMENT '主键',
    category   VARCHAR(30)  NOT NULL                              COMMENT '分类：入驻/交易/退款/争议/处罚/评价/账号/隐私',
    title      VARCHAR(100) NOT NULL                              COMMENT '条目标题（如"怎么成为商家"）',
    content    TEXT         NOT NULL                              COMMENT '条目正文（面向用户的口径）',
    keywords   VARCHAR(200)     NULL                              COMMENT '检索关键词（空格分隔）',
    status     TINYINT      NOT NULL DEFAULT 1                    COMMENT '1 启用 / 0 下线',
    updated_by BIGINT           NULL                              COMMENT '最近修改人（t_user.id）',
    created_at DATETIME     NOT NULL                              COMMENT '创建时间（由应用生成）',
    updated_at DATETIME         NULL                              COMMENT '最近修改时间（由应用生成）',
    PRIMARY KEY (id),
    KEY idx_category (category, status)                           COMMENT '按分类取启用条目'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手知识库表';

-- -----------------------------------------------------------------------------
--  25. t_agent_tool_log  工具调用审计（谁、什么工具、参数、耗时、成败）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS t_agent_tool_log (
    id              BIGINT       NOT NULL AUTO_INCREMENT          COMMENT '主键',
    conversation_id BIGINT           NULL                         COMMENT '所属会话（无会话的分析类调用为空）',
    user_id         BIGINT           NULL                         COMMENT '调用人',
    tool_name       VARCHAR(50)  NOT NULL                         COMMENT '工具名：searchServices / getStats / getDisputeBrief ...',
    args            LONGTEXT         NULL                         COMMENT '入参（JSON，已脱敏）',
    result_digest   VARCHAR(500)     NULL                         COMMENT '结果摘要（用于复盘，不存全量）',
    success         TINYINT      NOT NULL DEFAULT 1               COMMENT '1 成功 / 0 失败',
    latency_ms      INT              NULL                         COMMENT '耗时（毫秒）',
    created_at      DATETIME     NOT NULL                         COMMENT '创建时间（由应用生成）',
    PRIMARY KEY (id),
    KEY idx_conversation (conversation_id)                        COMMENT '按会话复盘',
    KEY idx_tool (tool_name, created_at)                          COMMENT '按工具统计'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '智能助手工具调用审计表';
