package com.flowgo.module.ticket.service;

import com.flowgo.common.api.TraceContext;
import com.flowgo.config.RabbitConfig;
import com.flowgo.module.ticket.cache.AgentCache;
import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.entity.TicketEvent;
import com.flowgo.module.ticket.entity.TicketGrabRecord;
import com.flowgo.module.ticket.grab.GrabCommand;
import com.flowgo.module.ticket.grab.GrabIdempotentGuard;
import com.flowgo.module.ticket.grab.GrabRecordWriter;
import com.flowgo.module.ticket.grab.FaultSwitch;
import com.flowgo.module.ticket.grab.GrabResult;
import com.flowgo.module.ticket.mapper.AgentMapper;
import com.flowgo.module.ticket.mapper.TicketEventMapper;
import com.flowgo.module.ticket.mapper.TicketMapper;
import com.flowgo.module.ticket.release.ReleaseScheduler;
import com.flowgo.module.ticket.statemachine.TicketStateMachine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 抢单核心服务。
 *
 * <h3>为什么这个方法不加 @Transactional</h3>
 * 抢单链路的顺序是：Redis 原子闸 → DB 条件更新 → 异步落记录 → 发 MQ。
 * 如果整个方法包在事务里，事务会持有数据库连接直到方法返回，
 * 而中间夹着 Redis 调用（可能 200ms）和 MQ 投递（可能 500ms）。
 * 800 并发下，Druid 的 20 个连接会在几秒内被占满，然后整站开始超时——
 * 连接池被"不必要地持有"是这类事故最常见的成因。
 *
 * <p>所以这里**只把 DB 写入放在一个短事务里**（{@link #grabInDb}），
 * 事务边界严格包住那一条 UPDATE，Redis 与 MQ 都在事务外。
 * 这是"事务要短"这条原则的具体落地，不是随手写的。
 *
 * <h3>为什么失败也要记 ticket_grab_record</h3>
 * 压测报告要回答"1500 人抢 50 单，失败率多少、失败原因分布如何"。
 * 只记成功的话这些问题全部答不出来，炸点实验也无法证明。
 */
@Service
public class GrabService {

    private static final Logger log = LoggerFactory.getLogger(GrabService.class);

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> grabTicketScript;
    private final DefaultRedisScript<Long> releaseTicketScript;
    private final TicketMapper ticketMapper;
    private final AgentMapper agentMapper;
    private final TicketEventMapper eventMapper;
    private final AgentCache agentCache;
    private final GrabIdempotentGuard idempotentGuard;
    private final ReleaseScheduler releaseScheduler;
    private final GrabRecordWriter recordWriter;
    private final FaultSwitch faultSwitch;

    public GrabService(StringRedisTemplate redis,
                       @Qualifier("grabTicketScript") DefaultRedisScript<Long> grabTicketScript,
                       @Qualifier("releaseTicketScript") DefaultRedisScript<Long> releaseTicketScript,
                       TicketMapper ticketMapper,
                       AgentMapper agentMapper,
                       TicketEventMapper eventMapper,
                       AgentCache agentCache,
                       GrabIdempotentGuard idempotentGuard,
                       ReleaseScheduler releaseScheduler,
                       GrabRecordWriter recordWriter,
                       FaultSwitch faultSwitch) {
        this.redis = redis;
        this.grabTicketScript = grabTicketScript;
        this.releaseTicketScript = releaseTicketScript;
        this.ticketMapper = ticketMapper;
        this.agentMapper = agentMapper;
        this.eventMapper = eventMapper;
        this.agentCache = agentCache;
        this.idempotentGuard = idempotentGuard;
        this.releaseScheduler = releaseScheduler;
        this.recordWriter = recordWriter;
        this.faultSwitch = faultSwitch;
    }

    /**
     * 抢单主链路。
     *
     * <pre>
     * 1. 幂等快路径：requestId 已有结果 → 直接返回，不重复执行
     * 2. 幂等加锁：同一 requestId 只允许一个线程跑
     * 3. 业务前置校验：工单可抢？坐席就绪？（这一步也可能被后来的并发绕过，仅用于快速失败）
     * 4. Redis 原子闸：Lua 一次完成"在线 + 未超限 + 占位 + 计数"
     * 5. DB 条件更新：owner_id IS NULL 的 CAS，0 行即失败
     * 6. 失败回滚 Redis（宁可少卖，不可超抢）
     * 7. 成功：异步记录 + 发延迟消息
     * </pre>
     */
    public GrabResult grab(GrabCommand cmd) {
        long startNanos = System.nanoTime();

        if (faultSwitch.skipIdempotent()) {
            // 实验 3：去掉幂等，同一次请求重复执行会各自走完整链路。
            return doGrab(cmd, startNanos);
        }

        // ---- 1. 幂等快路径 ----
        GrabResult cached = idempotentGuard.cachedResult(cmd.requestId());
        if (cached != null) {
            log.info("幂等命中，requestId={}, result={}", cmd.requestId(), cached);
            return cached;
        }

        // ---- 2. 幂等加锁 ----
        if (!idempotentGuard.tryLock(cmd.requestId())) {
            // 同一 requestId 正在被另一个线程执行。返回"冲突"，让客户端稍后重试。
            // 这里不等待，因为等待会占住 Tomcat 线程——恰恰是我们要避免的。
            return GrabResult.ALREADY_TAKEN;
        }

        try {
            GrabResult result = doGrab(cmd, startNanos);
            idempotentGuard.remember(cmd.requestId(), result);
            return result;
        } finally {
            idempotentGuard.unlock(cmd.requestId());
        }
    }

    private GrabResult doGrab(GrabCommand cmd, long startNanos) {
        // ---- 3. 业务前置校验 ----
        Ticket ticket = ticketMapper.selectById(cmd.ticketId());
        if (ticket == null || !TicketStateMachine.isGrabbable(ticket.getStatus())) {
            recordAsync(cmd, GrabResult.TICKET_NOT_GRABBABLE, startNanos);
            return GrabResult.TICKET_NOT_GRABBABLE;
        }

        Map<String, String> meta = agentCache.metaOf(cmd.agentId());
        int maxConcurrent = 5;
        if (meta.containsKey("maxConcurrent")) {
            try {
                maxConcurrent = Integer.parseInt(meta.get("maxConcurrent"));
            } catch (NumberFormatException ex) {
                log.warn("坐席 maxConcurrent 解析失败，agentId={}", cmd.agentId(), ex);
            }
        }

        // ---- 4. Redis 原子闸（故障注入实验 1a 可跳过）----
        Long redisVerdict;
        try {
            if (faultSwitch.skipLuaGate()) {
                redisVerdict = 1L;
            } else {
            redisVerdict = redis.execute(grabTicketScript,
                    List.of(ownerKey(cmd.ticketId()),
                            AgentCache.loadKey(cmd.agentId()),
                            AgentCache.stateKey(cmd.agentId())),
                    String.valueOf(cmd.agentId()),
                    String.valueOf(maxConcurrent),
                    String.valueOf(RabbitConfig.GRAB_TTL_MILLIS / 1000));
            }
        } catch (DataAccessResourceFailureException ex) {
            // Redis 挂了：直接拒绝，不降级到 DB。
            // 理由见 GrabResult.REDIS_UNAVAILABLE 的注释。
            log.error("Redis 不可用，抢单拒绝。ticketId={}, agentId={}", cmd.ticketId(), cmd.agentId(), ex);
            recordAsync(cmd, GrabResult.REDIS_UNAVAILABLE, startNanos);
            return GrabResult.REDIS_UNAVAILABLE;
        }

        long verdict = redisVerdict == null ? -3 : redisVerdict;
        if (verdict == -1) {
            recordAsync(cmd, GrabResult.AGENT_NOT_READY, startNanos);
            return GrabResult.AGENT_NOT_READY;
        }
        if (verdict == -2) {
            recordAsync(cmd, GrabResult.OVER_LIMIT, startNanos);
            return GrabResult.OVER_LIMIT;
        }
        if (verdict == 0) {
            recordAsync(cmd, GrabResult.ALREADY_TAKEN, startNanos);
            return GrabResult.ALREADY_TAKEN;
        }
        if (verdict != 1) {
            // -3 / 其它：脚本返回值异常，按基础设施故障处理
            log.error("抢单脚本返回未知结果 {}，ticketId={}", verdict, cmd.ticketId());
            recordAsync(cmd, GrabResult.REDIS_UNAVAILABLE, startNanos);
            return GrabResult.REDIS_UNAVAILABLE;
        }

        // ---- 5. DB 条件更新（第二道闸）----
        LocalDateTime expireAt = LocalDateTime.now().plusMinutes(RabbitConfig.GRAB_TTL_MILLIS / 60000);
        int affected;
        try {
            affected = grabInDb(cmd.ticketId(), cmd.agentId(), expireAt);
        } catch (RuntimeException ex) {
            log.error("抢单 DB 写入异常，回滚 Redis。ticketId={}", cmd.ticketId(), ex);
            rollbackRedis(cmd.ticketId(), cmd.agentId());
            recordAsync(cmd, GrabResult.DB_REJECTED, startNanos);
            return GrabResult.DB_REJECTED;
        }

        if (affected == 0) {
            // ---- 6. Redis 抢到但 DB 没抢到：以 DB 为准，回滚 Redis ----
            // 这是"宁可少卖，不可超抢"的具体实现。
            rollbackRedis(cmd.ticketId(), cmd.agentId());
            recordAsync(cmd, GrabResult.DB_REJECTED, startNanos);
            return GrabResult.DB_REJECTED;
        }

        // ---- 7. 成功：DB 负载冗余 + 异步记录 + 事件 + 延迟消息 ----
        bumpDbLoad(cmd.agentId(), 1);
        recordAsync(cmd, GrabResult.SUCCESS, startNanos);
        writeGrabEvent(cmd, ticket);
        scheduleRelease(cmd);

        return GrabResult.SUCCESS;
    }

    /**
     * DB 侧闸门，短事务。
     *
     * <p>事务里只有一条 UPDATE。它拿到行锁的时长远小于"事务包住整个方法"的方案，
     * 这是 800 并发能跑通的前提。
     */
    @Transactional(rollbackFor = Exception.class)
    public int grabInDb(long ticketId, long agentId, LocalDateTime expireAt) {
        if (faultSwitch.failDbCas()) {
            // 实验 2：恒定 0 行，模拟「Redis 放行了但 DB 没抢到」。
            return 0;
        }
        if (faultSwitch.skipDbCasGuard()) {
            // 实验 1b：去掉 owner_id IS NULL。这是**故意制造超抢**，
            // 必须与 1a 同时开才会出现（单独关 Lua 时 DB 还挡着，这本身就是双闸有效的证据）。
            return ticketMapper.grabCasUnguarded(ticketId, agentId, expireAt);
        }
        return ticketMapper.grabCas(ticketId, agentId, expireAt);
    }

    /**
     * 回滚 Redis 占位。
     *
     * <p>走 Lua 而不是直接 DEL：需要同时判断"占位是否仍属于这个坐席"并减计数，
     * 两步必须原子。分开做会出现"DEL 成功但 DECR 失败"导致计数永久偏高，
     * 该坐席从此永远抢不到单——这种 bug 在生产里极难复现。
     */
    void rollbackRedis(long ticketId, long agentId) {
        if (faultSwitch.skipReleaseRollback()) {
            // 实验 2：不回滚，观察 Redis 占位与 DB 状态如何分叉。
            return;
        }
        try {
            redis.execute(releaseTicketScript,
                    List.of(ownerKey(ticketId), AgentCache.loadKey(agentId)),
                    String.valueOf(agentId));
        } catch (RuntimeException ex) {
            // 回滚失败只记日志：残留的占位有 TTL 兜底（900 秒后自动消失），
            // 对账任务也会发现计数漂移。这里不重试，避免雪崩时放大流量。
            log.error("回滚 Redis 占位失败，ticketId={}, agentId={}，等 TTL 兜底", ticketId, agentId, ex);
        }
    }

    /**
     * 主动释放（坐席点"退回池"或超时释放的公共入口）。
     */
    public boolean release(long ticketId, long agentId) {
        int affected = ticketMapper.releaseCas(ticketId, agentId);
        if (affected == 0) {
            return false;
        }
        rollbackRedis(ticketId, agentId);
        bumpDbLoad(agentId, -1);
        eventMapper.insert(TicketEvent.of(ticketId, TicketEvent.EVENT_TIMEOUT_RELEASE, agentId, "释放回池"));
        return true;
    }

    /**
     * 同步维护 DB 侧负载冗余值（{@code agent.current_load}）。
     *
     * <p>为什么不能只靠 Redis：自动派单的候选筛选读的是 DB 这一列
     * （{@code AgentMapper.selectLeastLoaded} 的 {@code current_load < max_concurrent}），
     * 而抢单真正在改的是 Redis 计数。压测实测两边彻底脱节——
     * Redis 里 800 个坐席全是 5，DB 里 SUM 是 0，派单于是永远选同一批人。
     *
     * <p>为什么失败不抛：负载计数是**可收敛的冗余值**，不是真相源。
     * 写失败让整笔抢单回滚，等于用可用性换一个会被对账任务修好的数字。
     * 真相源永远是 Redis Lua 里的原子计数。
     */
    private void bumpDbLoad(long agentId, int delta) {
        try {
            agentMapper.bumpLoad(agentId, delta);
        } catch (RuntimeException ex) {
            log.error("维护 DB 坐席负载失败，agentId={}, delta={}，等对账任务修正", agentId, delta, ex);
        }
    }

    private void writeGrabEvent(GrabCommand cmd, Ticket ticket) {
        try {
            TicketEvent event = TicketEvent.of(cmd.ticketId(), TicketEvent.EVENT_GRAB, cmd.agentId(), null);
            event.setFromOwner(null);
            event.setToOwner(cmd.agentId());
            eventMapper.insert(event);
        } catch (RuntimeException ex) {
            // 事件流写失败不影响抢单结果——单已经抢到了，时间线缺一条比丢单轻得多。
            log.error("写抢单事件失败，ticketId={}", cmd.ticketId(), ex);
        }
    }

    /**
     * 安排 15 分钟后的自动释放。
     *
     * <p>失败**不回滚抢单**：单已经抢到，只是"没有自动释放的保障"。
     * 这种情况由 SLA 扫描任务兜底（它扫 grab_expire_at 过期的单）。
     * 把释放调度当成抢单的前置条件，会让 MQ 抖动直接变成抢单不可用——
     * 那就把一个次要依赖提升成了关键路径。
     *
     * <p>具体走 RabbitMQ 死信还是进程内定时器，由 {@link ReleaseScheduler} 的装配决定，
     * 抢单服务本身不关心。
     */
    private void scheduleRelease(GrabCommand cmd) {
        releaseScheduler.schedule(cmd.ticketId(), cmd.agentId(),
                Duration.ofMillis(RabbitConfig.GRAB_TTL_MILLIS));
    }

    /**
     * 异步写抢单尝试记录。
     *
     * <p>用独立线程池 + DiscardPolicy：记录是观测数据，丢了不影响业务。
     * 如果同步写，800 并发下每条抢单都要多一次 INSERT，
     * 数据库 QPS 直接翻倍，而这个 INSERT 对用户毫无价值。
     */
    private void recordAsync(GrabCommand cmd, GrabResult result, long startNanos) {
        int costMs = (int) ((System.nanoTime() - startNanos) / 1_000_000);
        TicketGrabRecord record = new TicketGrabRecord();
        record.setTicketId(cmd.ticketId());
        record.setAgentId(cmd.agentId());
        record.setResult(toRecordResult(result));
        record.setCostMs(costMs);
        record.setTraceId(TraceContext.currentTraceId());
        // 只入队，批量落库交给 GrabRecordWriter。主链路只付出一次 offer 的代价。
        recordWriter.offer(record);
    }

    /**
     * 把业务结果映射成记录表的 result 编码。
     *
     * <p><b>必须一一对应，不能有 default 兜底。</b>第一版这里写了
     * `default -> RESULT_DB_REJECTED`，结果「工单已不可抢」和「Redis 挂了」
     * 全被记成 DB 写入失败。压测报告里 DB_REJECTED 两万多条，看起来像数据库
     * 崩了，实际上那批请求连 Redis 都没进。用 switch 穷举（枚举少一个分支
     * 编译期就会报错）比 default 安全——这就是不用 default 的原因。
     */
    private int toRecordResult(GrabResult result) {
        return switch (result) {
            case SUCCESS -> TicketGrabRecord.RESULT_SUCCESS;
            case ALREADY_TAKEN -> TicketGrabRecord.RESULT_ALREADY_TAKEN;
            case OVER_LIMIT -> TicketGrabRecord.RESULT_OVER_LIMIT;
            case AGENT_NOT_READY -> TicketGrabRecord.RESULT_AGENT_OFFLINE;
            case POOL_FULL -> TicketGrabRecord.RESULT_POOL_FULL;
            case TICKET_NOT_GRABBABLE -> TicketGrabRecord.RESULT_NOT_GRABBABLE;
            case REDIS_UNAVAILABLE -> TicketGrabRecord.RESULT_REDIS_UNAVAILABLE;
            case MISSING_REQUEST_ID -> TicketGrabRecord.RESULT_BAD_REQUEST;
            case DB_REJECTED -> TicketGrabRecord.RESULT_DB_REJECTED;
        };
    }

    /** 抢单占位键。抽成方法是为了让 Lua 与 Java 用同一个拼接规则，避免两边不一致。 */
    static String ownerKey(long ticketId) {
        return "ticket:" + ticketId + ":owner";
    }
}
