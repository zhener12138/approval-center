package com.flowgo.module.flow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 流程节点定义。
 *
 * <p>approverType 决定「谁来审」：1 指定人 / 2 角色 / 3 发起人主管 / 4 部门负责人。
 * 这里刻意不做图形化编排——审批链只有一条，节点是两个，
 * 为了「可配置」去上一套 BPMN 引擎，是把简单问题复杂化。
 */
@Data
@TableName("flow_node")
public class FlowNode {

    public static final int APPROVER_USER = 1;
    public static final int APPROVER_ROLE = 2;
    public static final int APPROVER_STARTER_LEADER = 3;
    public static final int APPROVER_DEPT_HEAD = 4;

    public static final int SIGN_ANY = 1;
    public static final int SIGN_ALL = 2;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long flowDefId;
    private Integer seq;
    private String name;
    private Integer approverType;
    /** 指定人时为 user id，角色时为 role code */
    private String approverRef;
    private Integer signType;
    private Integer timeoutMinutes;
    /** 超时后 1 自动通过 2 自动升级 NULL 仅提醒 */
    private Integer autoAction;
}