-- ============================================================
-- V4：审批流种子数据
--
-- 全库只有一条审批链：工单退款/补偿类需要组长批一下。
-- 节点审批人取「发起人主管」——按部门往上找 LEADER 角色，
-- 找到第一个就算。找不到就发起失败，不生成无人认领的待办。
-- ============================================================

INSERT INTO flow_def (id, code, name, version, status) VALUES
  (1, 'TICKET_REFUND', '工单退款审批', 1, 1);

INSERT INTO flow_node (id, flow_def_id, seq, name, approver_type, approver_ref, sign_type, timeout_minutes, auto_action) VALUES
  (1, 1, 1, '组长审批', 3, NULL, 1, NULL, NULL);