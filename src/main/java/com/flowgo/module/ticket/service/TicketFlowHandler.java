package com.flowgo.module.ticket.service;

import com.flowgo.module.flow.service.FlowBizHandler;
import com.flowgo.module.notify.service.NotifyService;
import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.entity.TicketEvent;
import com.flowgo.module.ticket.mapper.AgentMapper;
import com.flowgo.module.ticket.mapper.TicketEventMapper;
import com.flowgo.module.ticket.mapper.TicketMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 审批结果落到工单上。
 *
 * <p>两条硬约束：
 * <ul>
 *   <li>这里跑在审批的事务里，所以不发 HTTP、不投 MQ 这类不可回滚的外部副作用。
 *       站内信是例外：{@link NotifyService#send} 只往 notify_message 插入一行，
 *       推送 WebSocket 注册在 afterCommit 上。所以通知与状态流转同生共死——
 *       状态没改成就不该告诉人家「已通过」。</li>
 *   <li>回调可能重入（审批流的 finish 是条件更新，正常只成功一次），
 *       但这里仍然用 status + version 条件更新兜底：多打一次不该报错，
 *       也不该把已完成的单改成待处理。</li>
 * </ul>
 */
@Component
public class TicketFlowHandler implements FlowBizHandler {

    private static final Logger log = LoggerFactory.getLogger(TicketFlowHandler.class);

    private final TicketMapper ticketMapper;
    private final TicketEventMapper eventMapper;
    private final AgentMapper agentMapper;
    private final NotifyService notifyService;

    public TicketFlowHandler(TicketMapper ticketMapper, TicketEventMapper eventMapper,
                             AgentMapper agentMapper, NotifyService notifyService) {
        this.ticketMapper = ticketMapper;
        this.eventMapper = eventMapper;
        this.agentMapper = agentMapper;
        this.notifyService = notifyService;
    }

    @Override
    public String bizType() {
        return "TICKET";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void onApproved(String bizNo) {
        Ticket t = load(bizNo);
        if (t == null) {
            log.warn("审批通过但工单不存在 bizNo={}", bizNo);
            return;
        }
        int affected = ticketMapper.transit(t.getId(), Ticket.STATUS_PENDING_REVIEW, Ticket.STATUS_COMPLETED, t.getVersion());
        if (affected == 0) {
            log.info("工单已不处于待审核，跳过 bizNo={}", bizNo);
            return;
        }
        eventMapper.insert(TicketEvent.of(t.getId(), TicketEvent.EVENT_APPROVE, null, "审核通过"));
        notifyOwner(t, "工单已通过审核", "工单 " + t.getTicketNo() + " 的退款审批已通过，可以结单了。");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void onRejected(String bizNo) {
        Ticket t = load(bizNo);
        if (t == null) {
            log.warn("审批驳回但工单不存在 bizNo={}", bizNo);
            return;
        }
        // 驳回打回「处理中」，不是打回「待抢」：单子已经有人接手并干过活，
        // 直接回池会让另一个坐席从头再来，前面的工作全白做。
        int affected = ticketMapper.transit(t.getId(), Ticket.STATUS_PENDING_REVIEW, Ticket.STATUS_PROCESSING, t.getVersion());
        if (affected == 0) {
            log.info("工单已不处于待审核，跳过 bizNo={}", bizNo);
            return;
        }
        eventMapper.insert(TicketEvent.of(t.getId(), TicketEvent.EVENT_REJECT, null, "审核驳回，打回处理"));
        notifyOwner(t, "工单审核被驳回", "工单 " + t.getTicketNo() + " 被驳回到处理中，请补充材料后重新提交。");
    }

    /**
     * 通知工单当前的处理人。
     *
     * <p>只发给坐席，不发客户：客户没有登录账号，他收到的消息靠工单详情页展示。
     * 单子没有被认领时（ownerId 为空）跳过——那种单子还在池子里，
     * 本来就不该有人收到「你的单通过了」。
     */
    private void notifyOwner(Ticket t, String title, String content) {
        if (t.getOwnerId() == null) {
            log.info("工单无归属坐席，跳过通知 ticketId={}", t.getId());
            return;
        }
        // ownerId 是坐席 id，不是用户 id。两张表的主键都从 1 开始，直接当 userId 用
        // 不会报错，只会发错人——实测踩过：工单属于坐席 3（agent3），消息发给了
        // 用户 3（agent2），收件人点开列表却找不到那张单。
        Agent agent = agentMapper.selectById(t.getOwnerId());
        if (agent == null || agent.getUserId() == null) {
            log.warn("工单归属坐席不存在，跳过通知 ticketId={} ownerId={}", t.getId(), t.getOwnerId());
            return;
        }
        try {
            notifyService.send(agent.getUserId(), title, content);
        } catch (RuntimeException ex) {
            // 这里必须说清一件容易被误读的事：send 是 REQUIRED 传播，加进的是同一个事务，
            // 它一旦抛异常，当前事务已经被标记 rollback-only，这个 catch 挡不住最终回滚——
            // 所以不要把这段理解成「通知失败不影响审批」，那样写是自我安慰。
            // 保留 catch 的真实作用只有一个：把异常记在出现它的地方，日志里能直接看到
            // 是哪张单的通知出的问题，不用去翻 UnexpectedRollbackException 的堆栈。
            // 不给 send 加 REQUIRES_NEW 也是刻意的：那会让「审批回滚了但通知已发出去」变成可能，
            // 告诉人家「已通过」而库里其实没有，比少一条通知严重得多。
            log.warn("审批结果通知失败 ticketId={} userId={}", t.getId(), agent.getUserId(), ex);
        }
    }

    private Ticket load(String bizNo) {
        int dash = bizNo.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            return ticketMapper.selectById(Long.parseLong(bizNo.substring(dash + 1)));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}