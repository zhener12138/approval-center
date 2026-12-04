package com.flowgo.module.ticket.sla;

import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.grab.FaultSwitch;
import com.flowgo.module.ticket.mapper.TicketMapper;
import com.flowgo.module.ticket.service.GrabService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * SLA 超时扫描。
 *
 * <h3>为什么需要「分片」这件事</h3>
 * 10 个实例同时执行 WHERE status IN (2,3) AND sla_due_at &lt;= NOW() LIMIT 200，
 * 每一次都是同一段索引上的范围扫描。MySQL 的行锁在这里帮不上忙（读不阻塞读），
 * 所以 10 个实例会同时读到同一批 200 行，然后同时尝试更新——
 * 10 倍无效查询 + 9 次必然失败的 CAS。
 *
 * <p>这就是「定时任务惊群」在企业系统里最常见的形态。解法不是加锁，
 * 而是让每个实例扫不同的数据分片：用 MOD(id, shardTotal) = shardIndex。
 * 分片键选 id 而不是 sla_due_at，因为 id 分布均匀，而 sla_due_at
 * 在业务上天然聚集（同一批工单同时到期）。
 *
 * <h3>为什么还要令牌</h3>
 * 实例数是变化的（扩容、发布、宕机）。如果按「实例 IP 哈希」分片，
 * 扩一台机器就会导致整个分片映射变化，所有实例的扫描范围瞬间全变。
 * 用 Redis 令牌（sla:shard:数字）做租约，TTL 到期自动释放，
 * 实例数量变化时只需重新抢令牌，不需要改任何配置。
 *
 * <p>令牌机制的代价是：如果某个实例持有令牌但挂了，那个分片在 TTL 内没人扫
 * （最长 30 秒）。这个延迟对 SLA 扫描完全可接受，而如果为此做成强一致的分片
 * 协调（ZooKeeper / etcd），复杂度会翻十倍——这是典型的「用错工具」。
 */
@Component
public class SlaScanner {

    private static final Logger log = LoggerFactory.getLogger(SlaScanner.class);

    private static final int SHARD_TOTAL = 8;
    private static final Duration SHARD_LEASE = Duration.ofSeconds(30);
    private static final int BATCH_SIZE = 200;

    private final TicketMapper ticketMapper;
    private final GrabService grabService;
    private final StringRedisTemplate redis;
    private final FaultSwitch faultSwitch;

    public SlaScanner(TicketMapper ticketMapper, GrabService grabService, StringRedisTemplate redis,
                      FaultSwitch faultSwitch) {
        this.ticketMapper = ticketMapper;
        this.grabService = grabService;
        this.redis = redis;
        this.faultSwitch = faultSwitch;
    }

    /** 扫描间隔由 ScheduledConfig 注入，这里不硬编码配置键，避免与应用配置耦合。 */
    @Scheduled(fixedDelay = 60000L, initialDelay = 20000L)
    public void scan() {
        // 炸点实验 4 的开关：关掉分片与租约，让每个实例都扫全表。
        // 这是把「设计里被解决掉的问题」重新放出来，用来证明分片不是装饰。
        boolean singleShard = faultSwitch.slaSingleShard();
        int shardTotal = singleShard ? 1 : SHARD_TOTAL;
        int shardIndex = singleShard ? 0 : acquireShard();
        if (shardIndex < 0) {
            // 没抢到任何分片：说明别的实例已经把 8 个分片全租走了。
            // 这是正常的多实例状态，直接跳过，不告警。
            log.debug("本实例未获得 SLA 分片租约，跳过本轮");
            return;
        }

        try {
            List<Ticket> expired = ticketMapper.selectSlaBreached(
                    LocalDateTime.now(), shardTotal, shardIndex, BATCH_SIZE);

            if (expired.isEmpty()) {
                return;
            }

            int released = 0;
            int noop = 0;
            for (Ticket ticket : expired) {
                // 超时处理策略：只把占用释放回池，不直接关单。
                // 直接关单会让客户的问题无人处理，那是事故不是兜底。
                if (ticket.getOwnerId() != null) {
                    if (grabService.release(ticket.getId(), ticket.getOwnerId())) {
                        released++;
                    } else {
                        // releaseCas 影响 0 行：这批数据别人已经处理过了。
                        // 无分片时这个值会接近 hits 的 (实例数-1)/实例数，是惊群的直接证据。
                        noop++;
                    }
                }
            }
            log.info("SLA 本轮 shard={}/{} 命中={} 实际释放={} 空转={}",
                    shardIndex, shardTotal, expired.size(), released, noop);
        } catch (RuntimeException ex) {
            log.error("SLA 扫描失败，shard={}", shardIndex, ex);
        }
    }

    /**
     * 抢一个分片租约。
     *
     * @return 抢到的分片下标；一个都没抢到返回 -1
     */
    private int acquireShard() {
        for (int i = 0; i < SHARD_TOTAL; i++) {
            String key = "sla:shard:" + i;
            Boolean ok = redis.opsForValue().setIfAbsent(key, "1", SHARD_LEASE);
            if (Boolean.TRUE.equals(ok)) {
                return i;
            }
        }
        return -1;
    }
}