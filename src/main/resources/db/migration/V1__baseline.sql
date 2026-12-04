-- V1 基线：审批中心全部表结构
-- 约定：所有业务表带 created_at / updated_at；需要并发控制的带 version；状态用 tinyint 而非枚举字符串

CREATE TABLE sys_dept (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    parent_id    BIGINT       NOT NULL DEFAULT 0,
    path         VARCHAR(255) NOT NULL COMMENT '祖先路径 /1/5/9/，子树查询用 path LIKE 前缀',
    name         VARCHAR(64)  NOT NULL,
    sort         INT          NOT NULL DEFAULT 0,
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_dept_path (path)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='部门（树，path 冗余实现子树查询）';

CREATE TABLE sys_user (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    username      VARCHAR(64)  NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    real_name     VARCHAR(64)  NOT NULL,
    dept_id       BIGINT       NOT NULL,
    email         VARCHAR(128) DEFAULT NULL,
    status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_username (username),
    KEY idx_user_dept (dept_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户';

CREATE TABLE sys_role (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    code       VARCHAR(64) NOT NULL,
    name       VARCHAR(64) NOT NULL,
    data_scope TINYINT     NOT NULL DEFAULT 1 COMMENT '1 仅本人 2 本部门 3 本部门及下级 4 全部',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色（含数据权限范围）';

CREATE TABLE sys_user_role (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id),
    KEY idx_ur_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色';

CREATE TABLE sys_permission (
    id     BIGINT      NOT NULL AUTO_INCREMENT,
    code   VARCHAR(128) NOT NULL COMMENT '如 flow:task:approve',
    name   VARCHAR(64) NOT NULL,
    module VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_perm_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='功能权限点';

CREATE TABLE sys_role_permission (
    role_id       BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, permission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色-权限';

CREATE TABLE flow_def (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    code        VARCHAR(64)  NOT NULL,
    name        VARCHAR(128) NOT NULL,
    version     INT          NOT NULL DEFAULT 1,
    status      TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_flowdef_code_version (code, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程定义（code+version 唯一，发布后不可改）';

CREATE TABLE flow_node (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    flow_def_id    BIGINT       NOT NULL,
    seq            INT          NOT NULL COMMENT '节点顺序，从 1 开始',
    name           VARCHAR(64)  NOT NULL,
    approver_type  TINYINT      NOT NULL COMMENT '1 指定人 2 角色 3 发起人主管 4 部门负责人',
    approver_ref   VARCHAR(128) DEFAULT NULL COMMENT '指定人时为用户 id，角色时为 role code',
    sign_type      TINYINT      NOT NULL DEFAULT 1 COMMENT '1 或签 2 会签',
    timeout_minutes INT         DEFAULT NULL COMMENT 'NULL 表示不超时',
    auto_action    TINYINT      DEFAULT NULL COMMENT '超时后 1 自动通过 2 自动升级给上级 NULL 仅提醒',
    PRIMARY KEY (id),
    UNIQUE KEY uk_node_def_seq (flow_def_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程节点定义';

CREATE TABLE flow_instance (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    flow_def_id      BIGINT       NOT NULL,
    biz_no           VARCHAR(64)  NOT NULL COMMENT '业务单号，发起幂等键之一',
    title            VARCHAR(200) NOT NULL,
    form_json        JSON         NOT NULL,
    status           TINYINT      NOT NULL DEFAULT 1 COMMENT '1 进行中 2 通过 3 驳回 4 撤销',
    current_seq      INT          NOT NULL DEFAULT 1,
    starter_id       BIGINT       NOT NULL,
    starter_dept_id  BIGINT       NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_instance_biz (biz_no),
    KEY idx_instance_starter (starter_id, status),
    KEY idx_instance_status_seq (status, current_seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程实例';

CREATE TABLE flow_task (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    instance_id  BIGINT       NOT NULL,
    node_id      BIGINT       NOT NULL,
    node_seq     INT          NOT NULL,
    assignee_id  BIGINT       NOT NULL,
    status       TINYINT      NOT NULL DEFAULT 1 COMMENT '1 待办 2 已通过 3 已驳回 4 已转办 5 已超时关闭',
    comment      VARCHAR(500) DEFAULT NULL,
    due_at       DATETIME     DEFAULT NULL COMMENT 'SLA 截止时间',
    version      BIGINT       NOT NULL DEFAULT 0,
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at  DATETIME     DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_instance_node_assignee (instance_id, node_seq, assignee_id),
    KEY idx_task_todo (assignee_id, status, created_at) COMMENT '待办列表覆盖索引',
    KEY idx_task_due (status, due_at) COMMENT 'SLA 扫描索引'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批任务（待办/已办）';

CREATE TABLE flow_task_record (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    task_id     BIGINT       NOT NULL,
    instance_id BIGINT       NOT NULL,
    operator_id BIGINT       NOT NULL,
    action      TINYINT      NOT NULL COMMENT '1 通过 2 驳回 3 转办 4 加签 5 撤回 6 超时自动处理',
    comment     VARCHAR(500) DEFAULT NULL,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_record_instance (instance_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批操作流水（只追加，不修改）';

CREATE TABLE outbox_message (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    biz_key       VARCHAR(128) NOT NULL COMMENT '业务唯一键，消费端幂等用',
    topic         VARCHAR(64)  NOT NULL,
    payload       JSON         NOT NULL,
    status        TINYINT      NOT NULL DEFAULT 0 COMMENT '0 待发送 1 已发送 2 消费成功 3 消费失败待重试 4 死信',
    retry_count   INT          NOT NULL DEFAULT 0,
    next_retry_at DATETIME     DEFAULT NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_outbox_biz_key (biz_key),
    KEY idx_outbox_status_retry (status, next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本地消息表（事务内落库，事务外投递）';

CREATE TABLE notify_message (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    user_id     BIGINT       NOT NULL,
    channel     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 站内信 2 邮件',
    title       VARCHAR(200) NOT NULL,
    content     VARCHAR(1000) NOT NULL,
    status      TINYINT      NOT NULL DEFAULT 0 COMMENT '0 未读 1 已读',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_notify_user (user_id, status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='通知消息';

CREATE TABLE op_log (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    trace_id   VARCHAR(64)  NOT NULL,
    user_id    BIGINT       DEFAULT NULL,
    module     VARCHAR(64)  NOT NULL,
    action     VARCHAR(64)  NOT NULL,
    target     VARCHAR(128) DEFAULT NULL,
    detail     VARCHAR(2000) DEFAULT NULL,
    ip         VARCHAR(64)  DEFAULT NULL,
    cost_ms    INT          DEFAULT NULL,
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_oplog_user_time (user_id, created_at),
    KEY idx_oplog_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作审计日志';
