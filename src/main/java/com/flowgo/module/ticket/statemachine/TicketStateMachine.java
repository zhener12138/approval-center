package com.flowgo.module.ticket.statemachine;

import com.flowgo.module.ticket.entity.Ticket;

import java.util.Map;
import java.util.Set;

/**
 * 工单状态机（六态）。
 *
 * <pre>
 *   待分配(1) ──指派──▶ 待抢(2) ──抢单──▶ 处理中(3) ──提交──▶ 待审核(4) ──通过──▶ 已完成(5)
 *      │                  ▲                  │                    │
 *      │                  └──超时释放/退回────┘                    └──驳回──▶ 处理中(3)
 *      └──────────────────关闭──────────────────────────────────────────────▶ 已关闭(6)
 * </pre>
 *
 * <p><b>为什么做成静态 final 类而不是 Spring Bean</b>：它没有任何依赖，
 * 输入是 (from, to)，输出是 boolean。做成 Bean 的唯一后果是每个测试类
 * 都要起一次 Spring 上下文，几百个用例就是几百次容器启动。
 * 无状态纯函数脱离容器，测试直接 `assertFalse(TicketStateMachine.canTransit(...))`。
 * 这个取舍和 mediquery 项目里对话状态机的处理是同一个理由。
 *
 * <p><b>它的边界必须说清楚</b>：这里校验的是"业务上允不允许"，
 * 挡不住并发。两个线程同时读到状态 3 都判定"能转 4"，双重校验都会通过。
 * 真正的互斥靠 `UPDATE ... WHERE status = ? AND version = ?` 的条件更新，
 * 状态机只是把非法流转在**进入数据库之前**挡掉，省一次无效写。
 * 谁要是把它当成并发控制，就会写出"状态错乱但日志显示校验通过"的诡异 bug。
 */
public final class TicketStateMachine {

    /** 允许的状态转移。key = 起始状态，value = 可去的状态集合。 */
    private static final Map<Integer, Set<Integer>> ALLOWED = Map.of(
            Ticket.STATUS_PENDING_ASSIGN, Set.of(Ticket.STATUS_PENDING_GRAB, Ticket.STATUS_CLOSED),
            Ticket.STATUS_PENDING_GRAB, Set.of(Ticket.STATUS_PROCESSING, Ticket.STATUS_CLOSED),
            Ticket.STATUS_PROCESSING, Set.of(Ticket.STATUS_PENDING_REVIEW, Ticket.STATUS_PENDING_GRAB, Ticket.STATUS_CLOSED),
            Ticket.STATUS_PENDING_REVIEW, Set.of(Ticket.STATUS_COMPLETED, Ticket.STATUS_PROCESSING, Ticket.STATUS_CLOSED),
            // 已完成与已关闭都是终态：刻意不给出边。
            // 需要"重开"就走新建一张单并关联原单号，而不是复活旧单——
            // 复活会让历史统计与 SLA 计算全部失真。
            Ticket.STATUS_COMPLETED, Set.of(),
            Ticket.STATUS_CLOSED, Set.of());

    private TicketStateMachine() {
    }

    public static boolean canTransit(int from, int to) {
        Set<Integer> targets = ALLOWED.get(from);
        return targets != null && targets.contains(to);
    }

    public static Set<Integer> nextStates(int from) {
        return ALLOWED.getOrDefault(from, Set.of());
    }

    public static boolean isTerminal(int status) {
        return status == Ticket.STATUS_COMPLETED || status == Ticket.STATUS_CLOSED;
    }

    /** 是否为"可被抢"的状态。抢单入口用它做第一道业务校验。 */
    public static boolean isGrabbable(int status) {
        return status == Ticket.STATUS_PENDING_GRAB;
    }

    public static String nameOf(int status) {
        return switch (status) {
            case Ticket.STATUS_PENDING_ASSIGN -> "待分配";
            case Ticket.STATUS_PENDING_GRAB -> "待抢";
            case Ticket.STATUS_PROCESSING -> "处理中";
            case Ticket.STATUS_PENDING_REVIEW -> "待审核";
            case Ticket.STATUS_COMPLETED -> "已完成";
            case Ticket.STATUS_CLOSED -> "已关闭";
            default -> "未知(" + status + ")";
        };
    }
}
