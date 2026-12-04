package com.flowgo.module.ticket.service;

import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.flow.service.FlowService;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.entity.TicketComment;
import com.flowgo.module.ticket.entity.TicketEvent;
import com.flowgo.module.ticket.mapper.TicketCommentMapper;
import com.flowgo.module.ticket.mapper.TicketEventMapper;
import com.flowgo.module.ticket.mapper.TicketMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工单状态流转的规则约束。
 *
 * <p>这些用例针对的是「查完之后状态被别人改了」这条真实路径：
 * 状态机校验只能挡住在内存里就能判定的非法流转，挡不住并发。
 * 所以关键断言不是「抛了异常」，而是「条件更新返回 0 行时必须抛异常」。
 */
class TicketServiceTest {

    private final TicketMapper ticketMapper = mock(TicketMapper.class);
    private final TicketEventMapper eventMapper = mock(TicketEventMapper.class);
    private final TicketCommentMapper commentMapper = mock(TicketCommentMapper.class);
    private final FlowService flowService = mock(FlowService.class);
    private final TicketService service =
            new TicketService(ticketMapper, eventMapper, commentMapper, flowService);

    private Ticket ticket(int status, Long ownerId) {
        Ticket t = new Ticket();
        t.setId(1L);
        t.setTitle("打印机连不上");
        t.setStatus(status);
        t.setOwnerId(ownerId);
        t.setVersion(3L);
        return t;
    }

    @Test
    void submitReviewRejectsTicketOwnedByAnotherAgent() {
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_PROCESSING, 2002L));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.submitReview(1L, 1001L));

        assertEquals(ErrorCode.FORBIDDEN, ex.getErrorCode());
        // 关键：拒绝时不能留下任何写操作
        verify(ticketMapper, never()).transit(anyLong(), anyInt(), anyInt(), anyLong());
    }

    @Test
    void submitReviewRejectsIllegalStateBeforeTouchingDb() {
        // 待抢状态不能直接提交审核，这是状态机能判定的非法流转
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_PENDING_GRAB, 1001L));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.submitReview(1L, 1001L));

        assertEquals(ErrorCode.STATE_CONFLICT, ex.getErrorCode());
        verify(ticketMapper, never()).transit(anyLong(), anyInt(), anyInt(), anyLong());
    }

    @Test
    void submitReviewFailsWhenConditionalUpdateAffectsNoRow() {
        // 查到的是处理中，但条件更新返回 0：说明期间被别人改过。
        // 这时必须报 STATE_CONFLICT，绝不能在并发下静默成功。
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_PROCESSING, 1001L));
        when(ticketMapper.transit(1L, Ticket.STATUS_PROCESSING, Ticket.STATUS_PENDING_REVIEW, 3L))
                .thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.submitReview(1L, 1001L));

        assertEquals(ErrorCode.STATE_CONFLICT, ex.getErrorCode());
        // 状态没改成，审批也不能发起，否则会出现「待审核但没人能批」
        verify(flowService, never()).start(any(), any(), any(), any(), anyLong(), anyLong());
    }

    @Test
    void closeRejectsTerminalTicket() {
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_COMPLETED, 1001L));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.close(1L, 1L));

        assertEquals(ErrorCode.STATE_CONFLICT, ex.getErrorCode());
    }

    @Test
    void closeWritesEventOnlyAfterConditionalUpdateSucceeds() {
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_PROCESSING, 1001L));
        when(ticketMapper.transit(1L, Ticket.STATUS_PROCESSING, Ticket.STATUS_CLOSED, 3L)).thenReturn(1);

        service.close(1L, 9L);

        verify(eventMapper).insert(any(TicketEvent.class));
    }

    @Test
    void transferToSelfIsRejectedWithoutQuerying() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.transfer(1L, 1001L, 1001L));

        assertEquals(ErrorCode.BAD_REQUEST, ex.getErrorCode());
        verify(ticketMapper, never()).selectById(anyLong());
    }

    @Test
    void transferRollsBackWhenTargetAgentCannotGrab() {
        // 先退成功、再抢失败：必须抛异常把退的那一步一起回滚，
        // 否则会留下「工单在池里但原坐席计数没清」的脏状态。
        Ticket t = ticket(Ticket.STATUS_PROCESSING, 1001L);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        when(ticketMapper.releaseCas(1L, 1001L)).thenReturn(1);
        when(ticketMapper.grabCas(anyLong(), anyLong(), any(LocalDateTime.class))).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.transfer(1L, 1001L, 2002L));

        assertEquals(ErrorCode.STATE_CONFLICT, ex.getErrorCode());
        verify(eventMapper, never()).insert(any(TicketEvent.class));
    }

    @Test
    void commentRejectsBlankAndOverlongContent() {
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_PROCESSING, 1001L));

        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BusinessException.class,
                        () -> service.comment(1L, 1001L, "   ", false)).getErrorCode());

        String tooLong = "啊".repeat(2001);
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BusinessException.class,
                        () -> service.comment(1L, 1001L, tooLong, false)).getErrorCode());

        verify(commentMapper, never()).insert(any(TicketComment.class));
    }

    @Test
    void internalCommentFlagIsMappedToOne() {
        when(ticketMapper.selectById(1L)).thenReturn(ticket(Ticket.STATUS_PROCESSING, 1001L));
        ArgumentCaptor<TicketComment> captor = ArgumentCaptor.forClass(TicketComment.class);

        service.comment(1L, 1001L, "这条客户看不到", true);

        verify(commentMapper).insert(captor.capture());
        assertEquals(1, captor.getValue().getInternal());
    }
}