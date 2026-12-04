package com.flowgo.module.ticket.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 工单事件流——**只追加，永不 UPDATE**。
 *
 * <p>工单详情页的"时间线"直接读这张表，不做实时聚合。理由：
 * 工单的状态字段只保留当前值，历史必须另有载体；把历史做成事件流后，
 * "这张单为什么卡了 3 天"这种问题可以直接从时间线读出来，
 * 而不需要翻应用日志。
 *
 * <p>只追加的代价是表会一直长。缓解方式是按 ticket_id 做归档，
 * 当前阶段不做——200 万工单 × 平均 6 条事件 = 1200 万行，
 * 单表在这个量级仍然可用，过早分表是负债。
 */
@TableName("ticket_event")
public class TicketEvent {

    public static final int EVENT_CREATE = 1;
    public static final int EVENT_POOL_IN = 2;
    public static final int EVENT_GRAB = 3;
    public static final int EVENT_TRANSFER = 4;
    public static final int EVENT_SUBMIT_REVIEW = 5;
    public static final int EVENT_APPROVE = 6;
    public static final int EVENT_REJECT = 7;
    public static final int EVENT_CLOSE = 8;
    public static final int EVENT_TIMEOUT_RELEASE = 9;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ticketId;

    private Integer eventType;

    private Long operatorId;

    private Long fromOwner;

    private Long toOwner;

    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    public static TicketEvent of(long ticketId, int eventType, Long operatorId, String remark) {
        TicketEvent event = new TicketEvent();
        event.setTicketId(ticketId);
        event.setEventType(eventType);
        event.setOperatorId(operatorId);
        event.setRemark(remark);
        return event;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTicketId() { return ticketId; }
    public void setTicketId(Long ticketId) { this.ticketId = ticketId; }
    public Integer getEventType() { return eventType; }
    public void setEventType(Integer eventType) { this.eventType = eventType; }
    public Long getOperatorId() { return operatorId; }
    public void setOperatorId(Long operatorId) { this.operatorId = operatorId; }
    public Long getFromOwner() { return fromOwner; }
    public void setFromOwner(Long fromOwner) { this.fromOwner = fromOwner; }
    public Long getToOwner() { return toOwner; }
    public void setToOwner(Long toOwner) { this.toOwner = toOwner; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
