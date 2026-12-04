package com.flowgo.module.ticket.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.LocalDateTime;

/**
 * 工单。
 *
 * <p>{@code ownerId} 是抢单的**唯一真相源**：Redis 里的占位只是加速判断，
 * 真正的"这张单归谁"永远看这一列是否为 NULL。所有"是否已被抢"的最终裁决
 * 都落在这一个字段上。
 *
 * <p>{@code version} 用于两类并发控制：①状态流转（乐观锁，防止两个坐席同时提交审核）
 * ②转派（防止 A 转派给 B 的同时 B 被 C 抢到）。
 *
 * <p>{@code grabExpireAt} 与 RabbitMQ 的 TTL 是两份信息：MQ 负责"到点通知"，
 * 这一列负责"通知到达时判断还能不能释放"。不存这一列的话，消息延迟 10 分钟
 * 到达时无法区分"该释放"和"他已经开工了别动"。
 */
@TableName("ticket")
public class Ticket {

    /** 工单状态。用 tinyint 存，不用枚举字符串：索引更小，且改名的成本低。 */
    public static final int STATUS_PENDING_ASSIGN = 1;
    public static final int STATUS_PENDING_GRAB = 2;
    public static final int STATUS_PROCESSING = 3;
    public static final int STATUS_PENDING_REVIEW = 4;
    public static final int STATUS_COMPLETED = 5;
    public static final int STATUS_CLOSED = 6;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private String ticketNo;

    private String title;

    private String content;

    private String category;

    /** 1 最高 5 最低。只影响列表排序，不影响抢单权重（见设计基线 F1）。 */
    private Integer priority;

    private Integer status;

    private Long poolId;

    /** NULL = 未被占用。抢单的第一道判断看 Redis，最终一致性看这一列。 */
    private Long ownerId;

    private LocalDateTime slaDueAt;

    /** 抢到后必须在此时间之前开工，否则自动释放回池。 */
    private LocalDateTime grabExpireAt;

    @Version
    private Long version;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    private LocalDateTime finishedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getTicketNo() { return ticketNo; }
    public void setTicketNo(String ticketNo) { this.ticketNo = ticketNo; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public Integer getPriority() { return priority; }
    public void setPriority(Integer priority) { this.priority = priority; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Long getPoolId() { return poolId; }
    public void setPoolId(Long poolId) { this.poolId = poolId; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public LocalDateTime getSlaDueAt() { return slaDueAt; }
    public void setSlaDueAt(LocalDateTime slaDueAt) { this.slaDueAt = slaDueAt; }
    public LocalDateTime getGrabExpireAt() { return grabExpireAt; }
    public void setGrabExpireAt(LocalDateTime grabExpireAt) { this.grabExpireAt = grabExpireAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
}
