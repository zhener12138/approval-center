package com.flowgo.module.ticket.cache;

import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.mapper.AgentMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 坐席元信息缓存（状态 / 并发上限）。
 *
 * <p><b>为什么要缓存</b>：抢单主链路每次都要知道"这个坐席在线吗、上限多少"。
 * 如果每次都查 DB，2000 QPS 就是 2000 次单表查询——虽然走主键索引不慢，
 * 但它占的是 Druid 那 20 个连接。抢单链路本该只碰 Redis，
 * 多一次 DB 往返就多一分被慢查询拖住的风险。
 *
 * <p><b>为什么用 Redis 而不是本地 Caffeine</b>：坐席状态是**跨实例共享**的。
 * A 实例缓存的"在线"在 B 实例看可能是"离线"（他刚在 B 上切换了状态）。
 * 本地缓存的一致性窗口至少是一个 TTL，而 Redis 是唯一真相。
 * 本地缓存只适合"永不变更"的数据，坐席状态恰恰是最易变的。
 *
 * <p><b>TTL 60 秒的取舍</b>：状态变更时主动 DEL 这个 key（写后失效），
 * TTL 只是兜底，防止某次 DEL 失败导致脏数据永久驻留。
 * 因此正常路径下不会读到 60 秒前的状态，TTL 只在异常路径起作用。
 */
@Component
public class AgentCache {

    private static final Logger log = LoggerFactory.getLogger(AgentCache.class);
    private static final Duration TTL = Duration.ofSeconds(60);

    private static final String KEY_META = "agent:%d:meta";
    private static final String KEY_STATE = "agent:%d:state";
    private static final String KEY_LOAD = "agent:%d:load";

    private final StringRedisTemplate redis;
    private final AgentMapper agentMapper;

    public AgentCache(StringRedisTemplate redis, AgentMapper agentMapper) {
        this.redis = redis;
        this.agentMapper = agentMapper;
    }

    public static String metaKey(long agentId) {
        return String.format(KEY_META, agentId);
    }

    public static String stateKey(long agentId) {
        return String.format(KEY_STATE, agentId);
    }

    public static String loadKey(long agentId) {
        return String.format(KEY_LOAD, agentId);
    }

    /**
     * 取坐席元信息；缓存缺失时回源 DB 并回填。
     *
     * <p>回填失败不抛异常——缓存写不进去只意味着下次还要查 DB，
     * 不该让抢单请求因为"写缓存失败"而失败。这是"缓存是优化不是依赖"的原则。
     */
    public Map<String, String> metaOf(long agentId) {
        String key = metaKey(agentId);
        Map<Object, Object> cached = redis.opsForHash().entries(key);
        if (!cached.isEmpty()) {
            Map<String, String> result = new HashMap<>(4);
            cached.forEach((k, v) -> result.put(String.valueOf(k), String.valueOf(v)));
            return result;
        }

        Agent agent = agentMapper.selectById(agentId);
        if (agent == null) {
            return Map.of();
        }

        Map<String, String> result = Map.of(
                "poolId", String.valueOf(agent.getPoolId()),
                "maxConcurrent", String.valueOf(agent.getMaxConcurrent()),
                "tenantId", String.valueOf(agent.getTenantId()),
                "status", String.valueOf(agent.getStatus()));

        try {
            redis.opsForHash().putAll(key, result);
            redis.expire(key, TTL);
            // 状态键单独存一个字符串，因为 Lua 脚本里是 GET 它，不能是 hash
            redis.opsForValue().setIfAbsent(stateKey(agentId), String.valueOf(agent.getStatus()), TTL);
        } catch (RuntimeException ex) {
            log.warn("回填坐席缓存失败，agentId={}", agentId, ex);
        }
        return result;
    }

    /** 坐席状态变更后主动失效，避免 TTL 窗口内读到旧状态。 */
    public void evict(long agentId) {
        redis.delete(metaKey(agentId));
        redis.delete(stateKey(agentId));
    }
}
