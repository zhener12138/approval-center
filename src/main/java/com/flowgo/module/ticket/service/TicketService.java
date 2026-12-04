package com.flowgo.module.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.flow.service.FlowService;
import com.flowgo.module.rbac.scope.DataScope;
import com.flowgo.module.ticket.dto.CreateTicketRequest;
import com.flowgo.module.ticket.dto.TicketQuery;
import com.flowgo.module.ticket.dto.TicketView;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.entity.TicketEvent;
import com.flowgo.module.ticket.entity.TicketComment;
import com.flowgo.module.ticket.mapper.TicketCommentMapper;
import com.flowgo.module.ticket.mapper.TicketEventMapper;
import com.flowgo.module.ticket.mapper.TicketMapper;
import com.flowgo.module.ticket.statemachine.TicketStateMachine;
import com.flowgo.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 工单主流程：建单、查列表、查详情、提交审核、关闭。
 *
 * <p>与 {@link GrabService} 的分工：抢单链路的每一步都在和并发较劲
 * （Redis 闸门、条件更新、幂等），而这里的方法大多是单条记录的
 * 状态流转，因此可以用普通的短事务。把两类逻辑混在一个服务里，
 * 会导致「为了抢单的特殊性把普通接口也写得过度复杂」。
 */
@Service
public class TicketService {

    private static final Logger log = LoggerFactory.getLogger(TicketService.class);

    private static final DateTimeFormatter NO_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private static final int DEFAULT_SLA_MINUTES = 120;

    private final TicketMapper ticketMapper;
    private final TicketEventMapper eventMapper;
    private final TicketCommentMapper commentMapper;
    private final FlowService flowService;

    public TicketService(TicketMapper ticketMapper, TicketEventMapper eventMapper,
                         TicketCommentMapper commentMapper, FlowService flowService) {
        this.ticketMapper = ticketMapper;
        this.eventMapper = eventMapper;
        this.commentMapper = commentMapper;
        this.flowService = flowService;
    }

    /**
     * 建单并直接入池（状态 2 待抢）。
     *
     * <p>刻意不做「先建 1 待分配，再由派单器改成 2」：那会多一次状态流转和一次
     * 扫描，而当前业务里没有「需要人工先分池」的场景。等真有这个需求时再加，
     * 不要为了想象中的需求先加一层。
     */
    @Transactional(rollbackFor = Exception.class)
    public TicketView create(CreateTicketRequest req, long tenantId, Long creatorId) {
        Ticket ticket = new Ticket();
        ticket.setTicketNo(generateTicketNo());
        ticket.setTenantId(tenantId);
        ticket.setTitle(req.title());
        ticket.setContent(req.content());
        ticket.setPoolId(req.poolId() == null ? 0L : req.poolId());
        ticket.setPriority(req.priority() == null ? 3 : req.priority());
        ticket.setStatus(Ticket.STATUS_PENDING_GRAB);
        int slaMinutes = req.slaMinutes() == null ? DEFAULT_SLA_MINUTES : req.slaMinutes();
        ticket.setSlaDueAt(LocalDateTime.now().plusMinutes(slaMinutes));
        ticket.setVersion(0L);

        ticketMapper.insert(ticket);

        eventMapper.insert(TicketEvent.of(ticket.getId(), TicketEvent.EVENT_CREATE, creatorId, "创建工单"));
        eventMapper.insert(TicketEvent.of(ticket.getId(), TicketEvent.EVENT_POOL_IN, creatorId, "入池待抢"));

        log.info("建单成功 ticketId={}, no={}", ticket.getId(), ticket.getTicketNo());
        return TicketView.of(ticket, TicketStateMachine.nameOf(ticket.getStatus()));
    }

    /**
     * 分页查询。按 priority 升序（1 最急）再按创建时间升序（先来先服务）。
     *
     * <p>{@code @DataScope} 挂在这里而不是挂在 Controller：Controller 只做参数绑定，
     * 权限属于「能查哪些数据」的业务规则，跟查询语句同层才守得住——
     * 换个入口（定时任务、其它 Module 调用）也不会绕过去。
     */
    @DataScope
    public Page<TicketView> page(TicketQuery q, int pageNo, int pageSize, Long currentAgentId) {
        LambdaQueryWrapper<Ticket> w = new LambdaQueryWrapper<>();
        if (q.status() != null) {
            w.eq(Ticket::getStatus, q.status());
        }
        if (q.poolId() != null) {
            w.eq(Ticket::getPoolId, q.poolId());
        }
        if (q.keyword() != null && !q.keyword().isBlank()) {
            w.like(Ticket::getTitle, q.keyword());
        }
        if (Boolean.TRUE.equals(q.mineOnly())) {
            if (currentAgentId == null) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "当前账号未绑定坐席，无法查看「我的工单」");
            }
            w.eq(Ticket::getOwnerId, currentAgentId);
        }
        w.orderByAsc(Ticket::getPriority).orderByAsc(Ticket::getCreatedAt);

        Page<Ticket> p = ticketMapper.selectPage(new Page<>(pageNo, pageSize), w);
        Page<TicketView> result = new Page<>(p.getCurrent(), p.getSize(), p.getTotal());
        result.setRecords(p.getRecords().stream()
                .map(t -> TicketView.of(t, TicketStateMachine.nameOf(t.getStatus())))
                .toList());
        return result;
    }

    /**
     * 工单详情。
     *
     * <p>同样受数据权限约束：越权拿别人的单号来试，会得到 NOT_FOUND 而不是内容。
     * 这里不区分「不存在」与「无权查看」——区分了就等于提供一个探测器，
     * 让人可以靠状态码差异枚举出系统里有多少单。
     */
    @DataScope
    public TicketView detail(long ticketId) {
        Ticket t = ticketMapper.selectById(ticketId);
        if (t == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工单不存在");
        }
        return TicketView.of(t, TicketStateMachine.nameOf(t.getStatus()));
    }

    /**
     * 坐席提交审核（3 处理中 → 4 待审核）。
     *
     * <p>这里用 {@code transit} 的条件更新而不是「先查再改」：
     * 先查再改在并发下会两个请求都通过校验，然后都写成功，
     * 状态被覆盖两次而事件流记了两条。条件更新让第二个请求 affected=0。
     */
    @Transactional(rollbackFor = Exception.class)
    public void submitReview(long ticketId, long agentId) {
        Ticket t = ticketMapper.selectById(ticketId);
        if (t == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工单不存在");
        }
        if (t.getOwnerId() == null || t.getOwnerId() != agentId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能提交自己名下的工单");
        }
        if (!TicketStateMachine.canTransit(t.getStatus(), Ticket.STATUS_PENDING_REVIEW)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT,
                    "当前状态「" + TicketStateMachine.nameOf(t.getStatus()) + "」不能提交审核");
        }

        int affected = ticketMapper.transit(ticketId, Ticket.STATUS_PROCESSING,
                Ticket.STATUS_PENDING_REVIEW, t.getVersion());
        if (affected == 0) {
            // 极少数情况：查完之后状态被别人改了。这不算系统故障，是并发下的正常结果。
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "工单状态已变化，请刷新后重试");
        }
        eventMapper.insert(TicketEvent.of(ticketId, TicketEvent.EVENT_SUBMIT_REVIEW, agentId, "提交审核"));

        // 工单状态改完才发起审批，且两步在同一个事务里：
        // 若发起失败（比如部门里找不到组长），整笔回滚，工单不会停在「待审核但没人能批」。
        // bizNo 带 TICKET- 前缀，flow 模块据此路由回调；唯一索引挡住重复发起。
        flowService.start(FlowService.DEF_TICKET_REFUND,
                "TICKET-" + ticketId,
                "工单审核：" + t.getTitle(),
                "{\"ticketId\":" + ticketId + "}",
                CurrentUser.id(), CurrentUser.deptId());
    }

    /** 关闭工单。客户或管理员可关，终态。 */
    @Transactional(rollbackFor = Exception.class)
    public void close(long ticketId, long operatorId) {
        Ticket t = ticketMapper.selectById(ticketId);
        if (t == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工单不存在");
        }
        if (TicketStateMachine.isTerminal(t.getStatus())) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "工单已结束，无需重复关闭");
        }
        int affected = ticketMapper.transit(ticketId, t.getStatus(), Ticket.STATUS_CLOSED, t.getVersion());
        if (affected == 0) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "工单状态已变化，请刷新后重试");
        }
        eventMapper.insert(TicketEvent.of(ticketId, TicketEvent.EVENT_CLOSE, operatorId, "关闭工单"));
        log.info("关闭工单 ticketId={}, operator={}", ticketId, operatorId);
    }

    public List<TicketEvent> timeline(long ticketId) {
        return eventMapper.selectList(new LambdaQueryWrapper<TicketEvent>()
                .eq(TicketEvent::getTicketId, ticketId)
                .orderByAsc(TicketEvent::getId));
    }

    /**
     * 生成工单号。
     *
     * <p>时间戳 + 4 位随机数。**这里刻意不用自增序列**：
     * 序列在高并发下会成为单点（每次取号抢同一行），
     * 而工单号只需要人眼可读、便于检索，不要求严格连续。
     * 代价是理论上可能重复，所以数据库上还有唯一索引兜底——
     * 撞了就重试，概率足够低。
     */
    private String generateTicketNo() {
        return "T" + LocalDateTime.now().format(NO_FORMAT)
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
    }

    /**
     * 转派给另一个坐席。
     *
     * <p>为什么转派用「先退再抢」而不是一条 UPDATE 改 owner_id：
     * 直接改会让原坐席的 Redis 计数不减、新坐席的计数不加，
     * 两个人后续的并发上限判断全部失真。所以这里必须先��原坐席的占位，
     * 再按新坐席重新占一次——等价于「A 释放、B 抢到」，计数天然正确。
     *
     * <p>还原失败（比如 Redis 抖动）时整笔抛错回滚 DB：宁可转派失败让用户重试，
     * 也不要出现「DB 上已经换人、Redis 还记在旧人头上」的脏状态。
     */
    @Transactional(rollbackFor = Exception.class)
    public void transfer(long ticketId, long fromAgentId, long toAgentId) {
        if (fromAgentId == toAgentId) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能转派给自己");
        }
        Ticket t = requireTicket(ticketId);
        if (!java.util.Objects.equals(t.getOwnerId(), fromAgentId)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "这张工单不在你手上，无法转派");
        }
        if (!TicketStateMachine.canTransit(t.getStatus(), Ticket.STATUS_PROCESSING)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "当前状态不允许转派");
        }

        int released = ticketMapper.releaseCas(ticketId, fromAgentId);
        if (released == 0) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "工单状态已变化，请刷新后重试");
        }
        int grabbed = ticketMapper.grabCas(ticketId, toAgentId, LocalDateTime.now().plusMinutes(15));
        if (grabbed == 0) {
            // 抛异常让整笔回滚，releaseCas 的效果一并撤销。
            throw new BusinessException(ErrorCode.STATE_CONFLICT, "转派目标坐席当前不可用");
        }

        TicketEvent ev = TicketEvent.of(ticketId, TicketEvent.EVENT_TRANSFER, fromAgentId, "转派");
        ev.setFromOwner(fromAgentId);
        ev.setToOwner(toAgentId);
        eventMapper.insert(ev);
    }

    /** 追加工单回复。internal=true 是内部备注，客户不可见。 */
    public TicketComment comment(long ticketId, long authorId, String content, boolean internal) {
        requireTicket(ticketId);
        if (content == null || content.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回复内容不能为空");
        }
        if (content.length() > 2000) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回复内容不得超过 2000 字");
        }
        TicketComment c = new TicketComment();
        c.setTicketId(ticketId);
        c.setAuthorId(authorId);
        c.setContent(content);
        c.setInternal(internal ? 1 : 0);
        commentMapper.insert(c);
        return c;
    }

    /** 读回复列表；withInternal=false 时过滤掉内部备注（客户视角）。 */
    public List<TicketComment> comments(long ticketId, boolean withInternal) {
        requireTicket(ticketId);
        LambdaQueryWrapper<TicketComment> qw = new LambdaQueryWrapper<TicketComment>()
                .eq(TicketComment::getTicketId, ticketId)
                .orderByAsc(TicketComment::getId);
        if (!withInternal) {
            qw.eq(TicketComment::getInternal, 0);
        }
        return commentMapper.selectList(qw);
    }

    private Ticket requireTicket(long ticketId) {
        Ticket t = ticketMapper.selectById(ticketId);
        if (t == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工单不存在");
        }
        return t;
    }
}
