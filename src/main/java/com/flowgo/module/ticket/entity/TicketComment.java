package com.flowgo.module.ticket.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 工单回复。
 *
 * <p>{@code internal} 区分"客户可见"与"坐席内部备注"。这个字段看着不起眼，
 * 但它是数据权限之外的第二道口子：查询时要按当前用户角色强制加条件，
 * 客户角色永远只能看到 internal = 0 的记录。漏掉这一条会把内部吐槽推给客户。
 */
@TableName("ticket_comment")
public class TicketComment {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ticketId;

    private Long authorId;

    private String content;

    /** 1 = 内部备注，客户不可见。 */
    private Integer internal;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTicketId() { return ticketId; }
    public void setTicketId(Long ticketId) { this.ticketId = ticketId; }
    public Long getAuthorId() { return authorId; }
    public void setAuthorId(Long authorId) { this.authorId = authorId; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Integer getInternal() { return internal; }
    public void setInternal(Integer internal) { this.internal = internal; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
