package com.flowgo.module.flow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批操作流水，只追加不改。 */
@Data
@TableName("flow_task_record")
public class FlowTaskRecord {

    public static final int ACTION_APPROVE = 1;
    public static final int ACTION_REJECT = 2;
    public static final int ACTION_TRANSFER = 3;
    public static final int ACTION_ADD_SIGN = 4;
    public static final int ACTION_WITHDRAW = 5;
    public static final int ACTION_TIMEOUT = 6;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long taskId;
    private Long instanceId;
    private Long operatorId;
    private Integer action;
    private String comment;
    private LocalDateTime createdAt;
}