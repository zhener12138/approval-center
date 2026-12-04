-- 测试用 H2 schema：结构与 V1 迁移一致，去掉 MySQL 专有子句（ENGINE / JSON 类型 / 列 COMMENT）
CREATE TABLE IF NOT EXISTS sys_dept (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    parent_id BIGINT NOT NULL DEFAULT 0,
    path VARCHAR(255) NOT NULL,
    name VARCHAR(64) NOT NULL,
    sort INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sys_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    real_name VARCHAR(64) NOT NULL,
    dept_id BIGINT NOT NULL,
    email VARCHAR(128),
    status TINYINT NOT NULL DEFAULT 1,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sys_role (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(64) NOT NULL,
    data_scope TINYINT NOT NULL DEFAULT 1,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sys_user_role (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE IF NOT EXISTS sys_permission (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(128) NOT NULL UNIQUE,
    name VARCHAR(64) NOT NULL,
    module VARCHAR(64) NOT NULL
);

CREATE TABLE IF NOT EXISTS sys_role_permission (
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE IF NOT EXISTS flow_def (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    status TINYINT NOT NULL DEFAULT 1,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS flow_node (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    flow_def_id BIGINT NOT NULL,
    seq INT NOT NULL,
    name VARCHAR(64) NOT NULL,
    approver_type TINYINT NOT NULL,
    approver_ref VARCHAR(128),
    sign_type TINYINT NOT NULL DEFAULT 1,
    timeout_minutes INT,
    auto_action TINYINT
);

CREATE TABLE IF NOT EXISTS flow_instance (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    flow_def_id BIGINT NOT NULL,
    biz_no VARCHAR(64) NOT NULL UNIQUE,
    title VARCHAR(200) NOT NULL,
    form_json CLOB NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    current_seq INT NOT NULL DEFAULT 1,
    starter_id BIGINT NOT NULL,
    starter_dept_id BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS flow_task (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    instance_id BIGINT NOT NULL,
    node_id BIGINT NOT NULL,
    node_seq INT NOT NULL,
    assignee_id BIGINT NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    comment VARCHAR(500),
    due_at TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS flow_task_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id BIGINT NOT NULL,
    instance_id BIGINT NOT NULL,
    operator_id BIGINT NOT NULL,
    action TINYINT NOT NULL,
    comment VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS outbox_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    biz_key VARCHAR(128) NOT NULL UNIQUE,
    topic VARCHAR(64) NOT NULL,
    payload CLOB NOT NULL,
    status TINYINT NOT NULL DEFAULT 0,
    retry_count INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS notify_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    channel TINYINT NOT NULL DEFAULT 1,
    title VARCHAR(200) NOT NULL,
    content VARCHAR(1000) NOT NULL,
    status TINYINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS op_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    user_id BIGINT,
    module VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    target VARCHAR(128),
    detail VARCHAR(2000),
    ip VARCHAR(64),
    cost_ms INT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- ===== V2 工单域（与 V2__ticket_domain.sql 对齐）=====
CREATE TABLE IF NOT EXISTS ticket_pool (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(64) NOT NULL,
    skill_tags VARCHAR(255),
    max_capacity INT NOT NULL DEFAULT 0,
    status TINYINT NOT NULL DEFAULT 1,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_pool_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE IF NOT EXISTS agent (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    user_id BIGINT NOT NULL UNIQUE,
    pool_id BIGINT NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    max_concurrent INT NOT NULL DEFAULT 5,
    current_load INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS ticket (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    ticket_no VARCHAR(32) NOT NULL UNIQUE,
    title VARCHAR(200) NOT NULL,
    content CLOB NOT NULL,
    category VARCHAR(64) NOT NULL DEFAULT 'default',
    priority TINYINT NOT NULL DEFAULT 3,
    status TINYINT NOT NULL DEFAULT 1,
    pool_id BIGINT NOT NULL,
    owner_id BIGINT,
    sla_due_at TIMESTAMP,
    grab_expire_at TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS ticket_grab_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    agent_id BIGINT NOT NULL,
    result TINYINT NOT NULL,
    cost_ms INT,
    trace_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS ticket_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    event_type TINYINT NOT NULL,
    operator_id BIGINT,
    from_owner BIGINT,
    to_owner BIGINT,
    remark VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS ticket_comment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    content VARCHAR(2000) NOT NULL,
    internal TINYINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 种子数据：与 V3 的 MySQL 版本保持一致。
-- H2 在这里不做 CREATE INDEX —— 内存库数据量小，索引不影响任何断言，
-- 加了反而多一处需要和 MySQL 保持同步的维护点。
INSERT INTO sys_dept (id, parent_id, path, name, sort) VALUES (1, 0, '/1/', '客服中心', 1);
INSERT INTO sys_dept (id, parent_id, path, name, sort) VALUES (2, 1, '/1/2/', '一线坐席组', 1);
INSERT INTO sys_dept (id, parent_id, path, name, sort) VALUES (3, 1, '/1/3/', '售后组', 2);

INSERT INTO sys_role (id, code, name, data_scope) VALUES (1, 'ADMIN', '管理员', 4);
INSERT INTO sys_role (id, code, name, data_scope) VALUES (2, 'LEADER', '组长', 3);
INSERT INTO sys_role (id, code, name, data_scope) VALUES (3, 'AGENT', '坐席', 1);
INSERT INTO sys_role (id, code, name, data_scope) VALUES (4, 'CUSTOMER', '客户', 1);

-- 密码明文均为 123456
INSERT INTO sys_user (id, username, password_hash, real_name, dept_id, status) VALUES
  (1, 'admin',  '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '系统管理员', 1, 1),
  (2, 'agent1', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '坐席小王', 2, 1),
  (3, 'agent2', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '坐席小李', 2, 1),
  (4, 'agent3', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '坐席小张', 3, 1),
  (5, 'leader', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '售后组长', 3, 1);

INSERT INTO sys_user_role (user_id, role_id) VALUES (1, 1), (2, 3), (3, 3), (4, 3), (5, 2);

INSERT INTO sys_permission (id, code, name) VALUES
  (1, 'ticket:create', '创建工单'),
  (2, 'ticket:grab', '抢单'),
  (3, 'ticket:list', '查看工单列表'),
  (4, 'ticket:approve', '审核工单'),
  (5, 'ticket:admin', '工单管理');

INSERT INTO sys_role_permission (role_id, permission_id) VALUES
  (1, 1), (1, 2), (1, 3), (1, 4), (1, 5),
  (2, 3), (2, 4), (2, 5),
  (3, 2), (3, 3),
  (4, 1), (4, 3);

INSERT INTO ticket_pool (id, tenant_id, code, name, skill_tags, max_capacity, status) VALUES
  (1, 1, 'AFTER_SALE', '售后服务池', 'refund,logistics', 0, 1),
  (2, 1, 'TECH', '技术支持池', 'network,account', 0, 1);

INSERT INTO agent (id, tenant_id, user_id, pool_id, status, max_concurrent, current_load) VALUES
  (1, 1, 2, 1, 1, 5, 0),
  (2, 1, 3, 1, 1, 5, 0),
  (3, 1, 4, 2, 1, 5, 0);

CREATE TABLE IF NOT EXISTS ticket_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    event_type TINYINT NOT NULL,
    operator_id BIGINT,
    from_owner BIGINT,
    to_owner BIGINT,
    remark VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS ticket_comment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    content VARCHAR(2000) NOT NULL,
    internal TINYINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

