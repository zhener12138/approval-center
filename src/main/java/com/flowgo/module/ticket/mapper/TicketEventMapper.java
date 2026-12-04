package com.flowgo.module.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.ticket.entity.TicketEvent;
import org.apache.ibatis.annotations.Mapper;

/** 工单事件流 Mapper（只追加）。 */
@Mapper
public interface TicketEventMapper extends BaseMapper<TicketEvent> {
}
