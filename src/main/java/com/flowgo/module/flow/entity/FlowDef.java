package com.flowgo.module.flow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 流程定义。
 *
 * <p>code + version 唯一。发布后的定义不再修改，要改就发新版本——
 * 否则历史实例回溯时会读到一份和当初不一样的节点表，审批链路就说不清了。
 */
@Data
@TableName("flow_def")
public class FlowDef {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String code;
    private String name;
    private Integer version;
    /** 1 启用 0 停用 */
    private Integer status;
    private LocalDateTime createdAt;
}