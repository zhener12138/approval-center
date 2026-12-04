package com.flowgo.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Redis 与 Lua 脚本装配。
 *
 * <p>为什么用 StringRedisTemplate 而不是默认的 RedisTemplate：
 * 抢单用的都是计数器与占位键，全是字符串/整数，走 JDK 序列化会让
 * `redis-cli` 看到一堆 \xac\xed 乱码，线上排障时只能靠猜。
 * 字符串序列化让运维能直接 GET 看清状态——这个可观测性比省那点字节值钱。
 *
 * <p>Lua 脚本在启动时一次性读入内存，避免每次调用都读文件。
 * 注意：脚本内容一旦变化，Redis 端缓存的 SHA1 会失效并自动重载，
 * 但**正在执行中的脚本不会被打断**，所以改脚本不需要停机。
 */
@Configuration
public class RedisConfig {

    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    @Bean
    public DefaultRedisScript<Long> grabTicketScript() throws IOException {
        return loadLongScript("classpath:lua/grab_ticket.lua");
    }

    @Bean
    public DefaultRedisScript<Long> releaseTicketScript() throws IOException {
        return loadLongScript("classpath:lua/release_ticket.lua");
    }

    /**
     * 派单路径的 Redis 占位脚本。
     *
     * <p>存在的原因：自动派单走的是纯 DB 条件更新，绕过了 Lua 闸门，
     * 结果 Redis 里没有 owner 键。后果有两层，压测都实测到了：
     * ① 其他坐席的 Lua 闸门放行（以为没人占），白打一次 DB；
     * ② 到期释放时 release Lua 的 GET ownerKey 拿不到值，不加回 load，
     *    该坐席的 Redis 负载只增不减，很快被自己的计数挡在门外。
     */
    @Bean
    public DefaultRedisScript<Long> adoptTicketScript() throws IOException {
        return loadLongScript("classpath:lua/adopt_ticket.lua");
    }

    private DefaultRedisScript<Long> loadLongScript(String location) throws IOException {
        Resource resource = new PathMatchingResourcePatternResolver().getResource(location);
        String body = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setResultType(Long.class);
        script.setScriptText(body);
        return script;
    }
}
