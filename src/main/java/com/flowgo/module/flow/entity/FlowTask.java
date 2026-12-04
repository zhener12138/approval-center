package com.flowgo.module.flow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 审批任务（待办）。
 *
 * <p>唯一键 (instance_id, node_seq, assignee_id) 让重复派发变成一次数据库拒绝，
 * 而不是一条重复待办——同样的「用约束兜底幂等」思路，和抢单是一个套路。
 */
@Data
@TableName("flow_task")
public class FlowTask {

    public static final int STATUS_TODO = 1;
    public static final int STATUS_APPROVED = 2;
    public static final int STATUS_REJECTED = 3;
    public static final int STATUS_TRANSFERRED = 4;
    public static final int STATUS_TIMEOUT_CLOSED = 5;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long instanceId;
    private Long nodeId;
    private Integer nodeSeq;
    private Long assigneeId;
    private Integer status;
    private String comment;
    private LocalDateTime dueAt;
    private Long version;
    private LocalDateTime createdAt;
    private LocalDateTime finishedAt;
}