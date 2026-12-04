package com.flowgo.module.attachment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.attachment.entity.TicketAttachment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TicketAttachmentMapper extends BaseMapper<TicketAttachment> {

    @Select("SELECT * FROM ticket_attachment WHERE ticket_id = #{ticketId} ORDER BY id ASC")
    List<TicketAttachment> listByTicket(@Param("ticketId") long ticketId);
}