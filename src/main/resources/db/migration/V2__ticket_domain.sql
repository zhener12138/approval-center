-- V2：工单域（工单池 / 坐席 / 工单 / 抢单记录 / 事件流）
-- 设计要点：
-- 1) 工单的"抢"与电商秒杀是同一个数学模型（热点资源 + 原子占有 + 防重复），但业务是真的，
--    且没有"商品/库存/订单"这种一眼培训班的表名。
-- 2) 抢单靠 Redis Lua 做第一道闸（原子 + 低延迟），DB 的 UPDATE ... WHERE owner_id IS NULL 做第二道兜底。
--    两道都过才算抢到。只有 Redis 没 DB 会脏写，只有 DB 没 Redis 会把连接池打满。
-- 3) agent.current_load 是 DB 里的冗余计数，真实计数在 Redis（agent:{id}:load），DB 那份只用于
--    "Redis 全挂时的降级判断"和"对账"。两边都要有，是因为它们回答的是不同问题。

CREATE TABLE ticket_pool (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    code          VARCHAR(64)  NOT NULL,
    name          VARCHAR(64)  NOT NULL,
    skill_tags    VARCHAR(255) DEFAULT NULL COMMENT '逗号分隔技能标签，派单匹配用',
    max_capacity  INT          NOT NULL DEFAULT 0 COMMENT '池内同时在办上限，0 表示不限',
    status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_pool_tenant_code (tenant_id, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单池（技能组）';

CREATE TABLE agent (
    id             BIGINT   NOT NULL AUTO_INCREMENT,
    tenant_id      BIGINT   NOT NULL DEFAULT 0,
    user_id        BIGINT   NOT NULL,
    pool_id        BIGINT   NOT NULL,
    status         TINYINT  NOT NULL DEFAULT 1 COMMENT '0 离线 1 在线 2 忙碌',
    max_concurrent INT      NOT NULL DEFAULT 5 COMMENT '同时在办上限',
    current_load   INT      NOT NULL DEFAULT 0 COMMENT '冗余计数，真实值在 Redis，用于 Redis 不可用时降级',
    version        BIGINT   NOT NULL DEFAULT 0,
    created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_user (user_id),
    KEY idx_agent_pool_status (pool_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='坐席（客服/处理人）';

CREATE TABLE ticket (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    ticket_no       VARCHAR(32)  NOT NULL,
    title           VARCHAR(200) NOT NULL,
    content         TEXT         NOT NULL,
    category        VARCHAR(64)  NOT NULL DEFAULT 'default',
    priority        TINYINT      NOT NULL DEFAULT 3 COMMENT '1 最高 5 最低',
    status          TINYINT      NOT NULL DEFAULT 1 COMMENT '1 待分配 2 待抢 3 处理中 4 待审核 5 已完成 6 已关闭',
    pool_id         BIGINT       NOT NULL,
    owner_id        BIGINT       DEFAULT NULL COMMENT 'NULL 表示未被占用，这是抢单的唯一真相源',
    sla_due_at      DATETIME     DEFAULT NULL,
    grab_expire_at  DATETIME     DEFAULT NULL COMMENT '抢到后未开始处理则自动释放回池',
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    finished_at     DATETIME     DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_no (ticket_no),
    KEY idx_ticket_pool_grab (pool_id, status, priority, created_at) COMMENT '抢单列表覆盖索引',
    KEY idx_ticket_owner (owner_id, status) COMMENT '我的工单列表',
    KEY idx_ticket_sla (status, sla_due_at) COMMENT 'SLA 超时扫描'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单';

CREATE TABLE ticket_grab_record (
    id         BIGINT   NOT NULL AUTO_INCREMENT,
    ticket_id  BIGINT   NOT NULL,
    agent_id   BIGINT   NOT NULL,
    result     TINYINT  NOT NULL COMMENT '1 成功 2 已被抢 3 超出并发上限 4 坐席不在线 5 池容量已满',
    cost_ms    INT      DEFAULT NULL,
    trace_id   VARCHAR(64) DEFAULT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_grab_ticket (ticket_id, created_at),
    KEY idx_grab_agent (agent_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='抢单尝试记录（含失败，用于复现"超抢"和统计成功率）';

CREATE TABLE ticket_event (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id   BIGINT       NOT NULL,
    event_type  TINYINT      NOT NULL COMMENT '1 创建 2 入池 3 抢单成功 4 转派 5 提交审核 6 审核通过 7 驳回 8 关闭 9 超时释放',
    operator_id BIGINT       DEFAULT NULL,
    from_owner  BIGINT       DEFAULT NULL,
    to_owner    BIGINT       DEFAULT NULL,
    remark      VARCHAR(500) DEFAULT NULL,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_event_ticket (ticket_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单事件流（只追加，工单详情的"时间线"直接读这张表）';

CREATE TABLE ticket_comment (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id   BIGINT       NOT NULL,
    author_id   BIGINT       NOT NULL,
    content     VARCHAR(2000) NOT NULL,
    internal    TINYINT      NOT NULL DEFAULT 0 COMMENT '1 内部备注（不对客户可见）',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_comment_ticket (ticket_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单回复';

-- 审批流域与工单域通过 flow_instance.biz_no = ticket.ticket_no 关联，
-- 不额外加外键：跨域外键会让分库分表和异步流程都变难。
