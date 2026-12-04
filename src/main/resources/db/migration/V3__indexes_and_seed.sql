-- ============================================================
-- V3：补充索引与种子数据
--
-- 【修正记录】第一版 V3 在这里重复创建了 V2 已建过的 4 个索引
-- （idx_ticket_owner / idx_ticket_sla / uk_agent_user / uk_ticket_no），
-- 启动时直接报 `Duplicate key name 'idx_ticket_owner'`（MySQL 1061）。
-- 根因是建表时把「抢单列表」相关的索引用写在 CREATE TABLE 里，
-- 后来又按设计文档在 V3 补索引，两边没有对照就重复了。
-- 修法：V3 只补 V2 确实没有的索引，V2 已有的一个都不碰。
--
-- 索引不是「加得越多越快」：ticket 是抢单 UPDATE 的热点表，
-- 每多一个二级索引，每次 UPDATE 就多一次索引维护。所以只加查询真的用到的。
-- ============================================================
-- 待抢单查询：WHERE status=2 AND owner_id IS NULL ORDER BY priority, created_at
CREATE INDEX idx_ticket_pool_status ON ticket (status, owner_id, priority, created_at);
-- 抢到后未开工的自动释放：WHERE grab_expire_at <= NOW()
CREATE INDEX idx_ticket_grab_expire ON ticket (grab_expire_at);
-- 压测报告聚合：SELECT result, COUNT(*), AVG(cost_ms) FROM ticket_grab_record GROUP BY result
CREATE INDEX idx_grab_record_result ON ticket_grab_record (result, created_at);
-- 炸点实验 1 的观测查询：GROUP BY ticket_id HAVING COUNT(*) > 1
CREATE INDEX idx_grab_record_ticket ON ticket_grab_record (ticket_id, result);
-- 时间线按工单查（按 id 排序比 created_at 稳定，同秒内不会乱序）
CREATE INDEX idx_ticket_event_ticket ON ticket_event (ticket_id, id);
-- 自动派单：WHERE pool_id=? AND status=1 ORDER BY current_load ASC
CREATE INDEX idx_agent_dispatch ON agent (pool_id, status, current_load);
-- ------------------------------------------------------------
-- 种子数据：一个租户、一个部门、四个角色、两个账号、两个池、三个坐席
-- 密码统一是 123456 的 BCrypt（强度 10），仅供本地调试
-- ------------------------------------------------------------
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
-- module 是 NOT NULL 且无默认值：第一版种子漏了这一列，启动报
-- `Field 'module' doesn't have a default value`（MySQL 1364 / HY000）。
INSERT INTO sys_permission (id, code, name, module) VALUES
  (1, 'ticket:create', '创建工单', 'ticket'),
  (2, 'ticket:grab', '抢单', 'ticket'),
  (3, 'ticket:list', '查看工单列表', 'ticket'),
  (4, 'ticket:approve', '审核工单', 'ticket'),
  (5, 'ticket:admin', '工单管理', 'ticket');
INSERT INTO sys_role_permission (role_id, permission_id) VALUES
  (1, 1), (1, 2), (1, 3), (1, 4), (1, 5),
  (2, 3), (2, 4), (2, 5),
  (3, 2), (3, 3),
  (4, 1), (4, 3);
INSERT INTO ticket_pool (id, tenant_id, code, name, skill_tags, max_capacity, status) VALUES
  (1, 1, 'AFTER_SALE', '售后服务池', 'refund,logistics', 0, 1),
  (2, 1, 'TECH', '技术支持池', 'network,account', 0, 1);
-- 三个坐席分别对应 agent1/agent2/agent3
INSERT INTO agent (id, tenant_id, user_id, pool_id, status, max_concurrent, current_load) VALUES
  (1, 1, 2, 1, 1, 5, 0),
  (2, 1, 3, 1, 1, 5, 0),
  (3, 1, 4, 2, 1, 5, 0);