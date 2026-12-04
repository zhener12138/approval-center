package com.flowgo.module.ticket.dto;

/**
 * 工单列表查询条件。
 *
 * <p>所有字段都可为空，空表示不参与过滤。
 * 分页参数单独放，避免在业务查询对象里混进 page/size——
 * 那会让「查询什么」和「怎么取」两个关注点黏在一起。
 */
public record TicketQuery(
        /** 状态过滤，null 表示不过滤。 */
        Integer status,
        /** 工单池过滤。 */
        Long poolId,
        /** 关键字：标题模糊匹配。 */
        String keyword,
        /** 是否只看我的（当前坐席名下）。 */
        Boolean mineOnly
) {
}