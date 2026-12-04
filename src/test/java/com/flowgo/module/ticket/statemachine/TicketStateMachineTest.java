package com.flowgo.module.ticket.statemachine;

import com.flowgo.module.ticket.entity.Ticket;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 状态机是纯函数，所以测试不需要 Spring 上下文——这正是它不做成 Bean 的理由：
 * 一条规则改动能在一秒内跑完所有用例，而不是起容器等 8 秒。
 */
@DisplayName("工单状态机")
class TicketStateMachineTest {

    @Test
    @DisplayName("待抢 → 处理中 是合法流转")
    void pendingGrabToProcessing() {
        assertTrue(TicketStateMachine.canTransit(Ticket.STATUS_PENDING_GRAB, Ticket.STATUS_PROCESSING));
    }

    @Test
    @DisplayName("待抢 不能直接跳到 已完成")
    void pendingGrabCannotJumpToCompleted() {
        assertFalse(TicketStateMachine.canTransit(Ticket.STATUS_PENDING_GRAB, Ticket.STATUS_COMPLETED));
    }

    @Test
    @DisplayName("处理中 可以回池(超时释放/主动退回)")
    void processingCanReturnToPool() {
        assertTrue(TicketStateMachine.canTransit(Ticket.STATUS_PROCESSING, Ticket.STATUS_PENDING_GRAB));
    }

    @Test
    @DisplayName("待审核 被驳回后回到处理中，而不是回池")
    void pendingReviewRejectedGoesBackToProcessing() {
        assertTrue(TicketStateMachine.canTransit(Ticket.STATUS_PENDING_REVIEW, Ticket.STATUS_PROCESSING));
        assertFalse(TicketStateMachine.canTransit(Ticket.STATUS_PENDING_REVIEW, Ticket.STATUS_PENDING_GRAB),
                "驳回不能直接回池——单子已有人干过活，回池等于白做");
    }

    @Test
    @DisplayName("终态没有出边")
    void terminalHasNoOutgoing() {
        assertTrue(TicketStateMachine.isTerminal(Ticket.STATUS_COMPLETED));
        assertTrue(TicketStateMachine.isTerminal(Ticket.STATUS_CLOSED));
        assertEquals(0, TicketStateMachine.nextStates(Ticket.STATUS_COMPLETED).size());
        assertEquals(0, TicketStateMachine.nextStates(Ticket.STATUS_CLOSED).size());
    }

    @Test
    @DisplayName("只有状态 2 且无 owner 的工单可被抢")
    void grabbableOnlyWhenPendingGrab() {
        assertTrue(TicketStateMachine.isGrabbable(Ticket.STATUS_PENDING_GRAB));
        assertFalse(TicketStateMachine.isGrabbable(Ticket.STATUS_PROCESSING));
        assertFalse(TicketStateMachine.isGrabbable(Ticket.STATUS_PENDING_REVIEW));
    }

    @Test
    @DisplayName("每个状态都有可读名称，不会返回 null")
    void everyStatusHasName() {
        for (int s = 1; s <= 6; s++) {
            assertTrue(TicketStateMachine.nameOf(s) != null && !TicketStateMachine.nameOf(s).isBlank(),
                    "状态 " + s + " 缺少名称");
        }
    }
}