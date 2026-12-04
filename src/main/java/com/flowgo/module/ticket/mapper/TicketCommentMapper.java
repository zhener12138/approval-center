package com.flowgo.module.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.ticket.entity.TicketComment;
import org.apache.ibatis.annotations.Mapper;

/** 工单回复 Mapper。 */
@Mapper
public interface TicketCommentMapper extends BaseMapper<TicketComment> {
}
