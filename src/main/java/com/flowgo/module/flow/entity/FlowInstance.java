package com.flowgo.module.flow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 流程实例。
 *
 * <p>biz_no 唯一是发起幂等键：同一个业务单号重复发起会撞唯一索引，
 * 而不是产生两条并行审批链。这比「先查再插」可靠——查与插之间有窗口。
 */
@Data
@TableName("flow_instance")
public class FlowInstance {

    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_APPROVED = 2;
    public static final int STATUS_REJECTED = 3;
    public static final int STATUS_CANCELLED = 4;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long flowDefId;
    private String bizNo;
    private String title;
    private String formJson;
    private Integer status;
    private Integer currentSeq;
    private Long starterId;
    private Long starterDeptId;
    private Long version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}