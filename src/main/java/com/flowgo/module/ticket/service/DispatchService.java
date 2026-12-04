package com.flowgo.module.ticket.service;

import com.flowgo.config.RabbitConfig;
import com.flowgo.module.ticket.cache.AgentCache;
import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.entity.TicketEvent;
import com.flowgo.module.ticket.mapper.AgentMapper;
import com.flowgo.module.ticket.mapper.TicketEventMapper;
import com.flowgo.module.ticket.mapper.TicketMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 自动派单兜底。
 *
 * <h3>为什么要有它</h3>
 * 纯手抢的系统有个现实问题：冷门工单（难处理、耗时长）永远没人抢，在池子里躺到 SLA 超时。
 * 设计基线里定的规则是「入池 30 秒无人抢则系统派单」，派给当前负载最低的在线坐席。
 *
 * <h3>为什么用「最少负载」而不是轮询</h3>
 * 轮询假设所有单的处理成本相同。客服场景里 P1 事故单和 P5 咨询单的成本差 10 倍以上，
 * 轮询会让某个坐席连续吃到三张 P1，而旁边的人手上全是 P5。最少负载至少能保证苦活均摊。
 *
 * <h3>它和抢单的关系</h3>
 * 自动派单不抢跑手抢：它只处理「入池超过 30 秒仍未被人抢」的单。两条链路互不干扰，
 * 如果系统自动派了，坐席再点抢单会被 DB 的 owner_id IS NULL 条件挡住，返回「已被抢」
 * ——这正是设计意图。
 */
@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final TicketMapper ticketMapper;
    private final AgentMapper agentMapper;
    private final TicketEventMapper eventMapper;
    private final AgentCache agentCache;
    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> adoptTicketScript;
    private final DefaultRedisScript<Long> releaseScript;

    public DispatchService(TicketMapper ticketMapper,
                           AgentMapper agentMapper,
                           TicketEventMapper eventMapper,
                           AgentCache agentCache,
                           StringRedisTemplate redis,
                           @Qualifier("adoptTicketScript") DefaultRedisScript<Long> adoptTicketScript,
                           @Qualifier("releaseTicketScript") DefaultRedisScript<Long> releaseScript) {
        this.ticketMapper = ticketMapper;
        this.agentMapper = agentMapper;
        this.eventMapper = eventMapper;
        this.agentCache = agentCache;
        this.redis = redis;
        this.adoptTicketScript = adoptTicketScript;
        this.releaseScript = releaseScript;
    }

    /**
     * 定时扫描冷门工单并派给负载最低的坐席。
     *
     * <p>用 @Scheduled 而不是 MQ 延迟消息，因为这里的语义是「批量兜底」，
     * 不是「每张单一个定时器」。200 万工单如果每张都投一条延迟消息，
     * MQ 里的堆积量会是灾难性的。
     *
     * <p>多实例部署时会重复扫描，这里用 Redis 分布式锁（SETNX + 短 TTL）
     * 保证同一时刻只有一个实例在派单。锁的粒度是全局而不是分片，
     * 因为派单本身频率低（10 秒一次），没必要为它做分片复杂度。
     */
    @Scheduled(fixedDelay = 10000L, initialDelay = 15000L)
    public void autoDispatch() {
        String lockKey = "dispatch:lock";
        Boolean acquired = redis.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(9));
        if (!Boolean.TRUE.equals(acquired)) {
            // 别的实例正在派，直接返回。这里不等待，避免实例间互相拖慢。
            return;
        }

        try {
            List<Ticket> stale = ticketMapper.selectGrabbable(0L, 0L, 100);
            // 上面按 poolId=0 查询等价于扫全池；真实业务应按池逐个处理。
            // 当前版本为演示简化，注释说明这一点，不假装已经做完。
            for (Ticket ticket : stale) {
                tryDispatchOne(ticket);
            }
        } catch (RuntimeException ex) {
            log.error("自动派单扫描失败", ex);
        } finally {
            redis.delete(lockKey);
        }
    }

    private void tryDispatchOne(Ticket ticket) {
        List<Agent> candidates = agentMapper.selectLeastLoaded(ticket.getPoolId(), 1);
        if (candidates.isEmpty()) {
            // 没有可用坐席：保持原状，等下次扫描。不投递告警，
            // 因为「池里没人在线」是运营状态，不是系统故障。
            return;
        }

        Agent agent = candidates.get(0);

        // 先占 Redis 再改库，顺序不能反。
        // 压测前是「只改库、之后补 INCR」，实测两个后果：
        // ① Redis 里没有 ticket:{id}:owner，别人抢单时 Lua 闸门放行白白打库；
        // ② 到期释放脚本 GET 不到 owner，load 不加回，坐席计数只增不减。
        // adopt_ticket.lua 一次原子完成「占位 + 计数」，DB 失败再回滚。
        Long adopted = redis.execute(adoptTicketScript,
                List.of(GrabService.ownerKey(ticket.getId()), AgentCache.loadKey(agent.getId())),
                String.valueOf(agent.getId()),
                String.valueOf(RabbitConfig.GRAB_TTL_MILLIS / 1000));
        if (adopted == null || adopted != 1L) {
            // 别人刚占了位，本轮跳过。
            return;
        }

        int affected = ticketMapper.grabCas(ticket.getId(), agent.getId(), LocalDateTime.now().plusMinutes(15));
        if (affected == 0) {
            // DB 没抢到（派单期间被人抢先）：把 Redis 占位还回去，
            // 否则这个 key 会白白挂 15 分钟，期间谁都抢不到这张单。
            rollbackRedis(ticket.getId(), agent.getId());
            return;
        }

        // 派单走后门（不经 Lua 之外的入口），但 DB 冗余值仍要同步：
        // 否则 selectLeastLoaded 的 current_load 永远停在 0，下一次还会派给同一个人。
        agentMapper.bumpLoad(agent.getId(), 1);
        agentCache.evict(agent.getId());

        TicketEvent event = TicketEvent.of(ticket.getId(), TicketEvent.EVENT_GRAB,
                agent.getUserId(), "系统自动派单（超时无人抢）");
        event.setToOwner(agent.getId());
        eventMapper.insert(event);

        log.info("自动派单 ticketId={} -> agentId={}", ticket.getId(), agent.getId());
    }

    /** 回滚派单占位：脚本内部再判一次 owner 是不是自己，避免误删别人的。 */
    private void rollbackRedis(long ticketId, long agentId) {
        try {
            redis.execute(releaseScript,
                    List.of(GrabService.ownerKey(ticketId), AgentCache.loadKey(agentId)),
                    String.valueOf(agentId));
        } catch (RuntimeException ex) {
            log.error("派单回滚 Redis 失败，ticketId={}，等 TTL 自然过期", ticketId, ex);
        }
    }
}