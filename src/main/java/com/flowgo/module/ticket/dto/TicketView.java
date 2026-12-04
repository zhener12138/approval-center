package com.flowgo.module.ticket.dto;

import com.flowgo.module.ticket.entity.Ticket;

import java.time.LocalDateTime;

/**
 * 工单视图对象。
 *
 * <p>为什么不直接把实体返回给前端：
 * 实体里有 {@code version}、{@code deleted} 这类内部字段，
 * 也有以后可能加的内部备注。直接返回实体等于把数据库结构当接口契约，
 * 任何一次字段调整都会变成「前端跟着改」或者「字段泄露」。
 * 用一个显式的投影对象，改库的时候只需要改这一处映射。
 */
public record TicketView(
        Long id,
        String ticketNo,
        String title,
        String content,
        Integer status,
        String statusName,
        Integer priority,
        Long poolId,
        Long ownerId,
        LocalDateTime grabExpireAt,
        LocalDateTime slaDueAt,
        LocalDateTime createdAt
) {

    /** 从实体投影。放在 DTO 里而不是 Service 里，是为了让映射规则只有一处。 */
    public static TicketView of(Ticket t, String statusName) {
        return new TicketView(t.getId(), t.getTicketNo(), t.getTitle(), t.getContent(),
                t.getStatus(), statusName, t.getPriority(), t.getPoolId(), t.getOwnerId(),
                t.getGrabExpireAt(), t.getSlaDueAt(), t.getCreatedAt());
    }
}