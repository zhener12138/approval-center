package com.flowgo.module.ticket.sla;

import com.flowgo.module.ticket.mapper.AgentMapper;
import com.flowgo.module.ticket.mapper.TicketMapper;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 坐席负载对账任务。
 *
 * <p>为什么必须有它：{@code agent.current_load} 是**冗余值**，真相源有两处——
 * Redis 的 {@code agent:{id}:load}（抢单闸门用的原子计数）和 DB 的
 * {@code ticket} 表（谁手上真有活）。三条写入路径（Lua 抢单、自动派单、释放）
 * 各自维护冗余值，任何一条失败、回滚不彻底、进程被 kill，两边就会漂移。
 *
 * <p>漂移的后果不是数字难看，是**派单失效**：{@code selectLeastLoaded} 的条件是
 * {@code current_load < max_concurrent}，值偏小就继续往满员的人身上压，
 * 值偏大就让坐席明明闲着却永远抢不到单。
 *
 * <p>为什么按 {@code status=3} 计数：只有「处理中」占并发名额。
 * 待审核（4）的活已经交出去了，不该继续占着别人的机会。
 *
 * <p>为什么分批：全表 {@code GROUP BY owner_id} 在 200 万单上是几千毫秒的锁，
 * 每分钟跑一次会在高峰直接变成一堵墙。这里只对 {@code status=3} 走索引，
 * 且一次只修 500 个坐席。
 */
@Slf4j
@Component
public class LoadReconcileTask {

    /** 单轮最多修正的坐席数，防止一次拉太多行把连接池占住。 */
    private static final int BATCH_SIZE = 500;

    private final AgentMapper agentMapper;
    private final TicketMapper ticketMapper;

    public LoadReconcileTask(AgentMapper agentMapper, TicketMapper ticketMapper) {
        this.agentMapper = agentMapper;
        this.ticketMapper = ticketMapper;
    }

    /**
     * 每 2 分钟对账一次。
     *
     * <p>没有做多实例互斥：这是幂等收敛操作，两个实例同时跑只会多写几次同样的值，
     * 不会把数据改错。为了省一个 Redis 抢锁的复杂度，这个取舍是划算的。
     */
    @Scheduled(fixedDelay = 120000L, initialDelay = 30000L)
    public void reconcile() {
        try {
            // 顺序不能反：先归零没有任何处理中单的坐席，再用分组结果覆盖有单的。
            // 反过来做的话，上一轮被清零的人如果这一轮刚好抢到单但还没写进分组快照，
            // 会被合并成一个更小的错值。两次操作都幂等，代价只是多一条 UPDATE。
            int fixed = 0;
            int scanned = 0;
            fixed += agentMapper.resetIdleLoad();
            List<Map<String, Object>> rows = ticketMapper.countProcessingGrouped();
            for (Map<String, Object> row : rows) {
                if (scanned++ >= BATCH_SIZE) {
                    break;
                }
                Object agentIdObj = row.get("agent_id");
                Object cntObj = row.get("cnt");
                if (agentIdObj == null || cntObj == null) {
                    continue;
                }
                long agentId = ((Number) agentIdObj).longValue();
                int actual = ((Number) cntObj).intValue();
                fixed += agentMapper.updateLoad(agentId, actual);
            }

            if (fixed > 0) {
                log.info("坐席负载对账完成，修正 {} 个坐席", fixed);
            }
        } catch (RuntimeException ex) {
            // 对账失败只记日志：它下一轮还会跑。让它抛出去会把 @Scheduled 线程打断。
            log.error("坐席负载对账失败，下一轮重试", ex);
        }
    }
}