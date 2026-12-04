package com.flowgo.module.ticket.grab;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 幂等第一层：requestId 去重。
 *
 * <p><b>它防的是"同一个客户端的重试"，不是"多个客户端抢同一张单"。</b>
 * 用户手抖点两次、网络超时后 SDK 自动重试、网关重发——这些场景里
 * 两次请求的 requestId 相同，第二次应当返回第一次的结果，而不是重新抢一次。
 *
 * <p>如果只有这一层，多端并发（PC + 手机同时点）会双双成功，因为它们各自
 * 生成不同的 requestId。所以还必须配合 DB 的 `owner_id IS NULL` 条件更新
 * 与 `(ticket_id, agent_id)` 唯一约束。两层各管一段，缺一不可。
 *
 * <p><b>为什么不用"处理中"占位（SETNX 后删除）</b>：那种做法只能挡住
 * "并发的重复请求"，挡不住"串行的重试"（第一次已经完成，第二次来时锁已释放）。
 * 这里改成"存结果"：第一次执行完把结果写进去，第二次直接读结果返回。
 * 代价是要存 60 秒的结果（用 Redis 的 SETEX），换来的是重试**必然返回一致答案**。
 */
@Component
public class GrabIdempotentGuard {

    private static final Logger log = LoggerFactory.getLogger(GrabIdempotentGuard.class);

    /** 结果缓存时长。比网络重试窗口（通常 30 秒）略长即可，不必太长。 */
    private static final Duration RESULT_TTL = Duration.ofSeconds(60);

    private static final String KEY_RESULT = "grab:req:%s";
    private static final String KEY_LOCK = "grab:lock:%s";

    private final StringRedisTemplate redis;

    public GrabIdempotentGuard(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 无锁快路径：如果这个 requestId 已经有结果，直接返回。
     *
     * @return 已缓存的结果；没有则返回 null
     */
    public GrabResult cachedResult(String requestId) {
        String value = redis.opsForValue().get(String.format(KEY_RESULT, requestId));
        if (value == null) {
            return null;
        }
        try {
            return GrabResult.valueOf(value);
        } catch (IllegalArgumentException ex) {
            // 缓存里是脏值（比如手工改过），当作没有缓存处理，让它重跑一次
            log.warn("幂等缓存值非法，requestId={}, value={}", requestId, value);
            return null;
        }
    }

    /**
     * 抢占式加锁：同一个 requestId 只允许一个线程进入执行。
     *
     * <p>注意这**不是业务锁**，它锁的是"这次请求"，粒度是 requestId 而不是 ticketId。
     * 业务互斥由 Lua 的 SET NX 和 DB 的条件更新负责，两者职责不重叠。
     *
     * @return true = 拿到了执行权；false = 另一个线程正在跑同一个 requestId
     */
    public boolean tryLock(String requestId) {
        Boolean ok = redis.opsForValue()
                .setIfAbsent(String.format(KEY_LOCK, requestId), "1", Duration.ofSeconds(10));
        return Boolean.TRUE.equals(ok);
    }

    public void unlock(String requestId) {
        redis.delete(String.format(KEY_LOCK, requestId));
    }

    /** 执行成功后缓存结果，供后续重试直接命中。 */
    public void remember(String requestId, GrabResult result) {
        try {
            redis.opsForValue().set(String.format(KEY_RESULT, requestId), result.name(), RESULT_TTL);
        } catch (RuntimeException ex) {
            // 缓存失败不影响本次结果，只是重试时会重跑一次（会被 DB 条件更新挡住）
            log.warn("缓存幂等结果失败，requestId={}", requestId, ex);
        }
    }
}
