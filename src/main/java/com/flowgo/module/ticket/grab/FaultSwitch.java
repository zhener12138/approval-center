package com.flowgo.module.ticket.grab;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 故障注入开关——**只服务于炸点复现实验**，默认全关。
 *
 * <p>为什么要有这个东西：抢单链路的每一道闸（Lua 原子闸 / DB 条件更新 / 幂等锁 /
 * 释放回滚 / SLA 分片）在没有对应防护时都会出事，但「会出事」是断言不是证据。
 * 面试时被问「你凭什么说 DB 条件是必需的」，唯一有说服力的回答是：
 * 关掉它，压测一遍，超抢的工单号现在就在我手上。
 *
 * <p>为什么用开关而不是改代码：改代码做实验，实验完就忘了改回来，
 * 下次跑出来的是被污染的基线；而且没法用同一次构建证明「同一份代码，
 * 只差一个开关，结果天差地别」——这才是因果，不是巧合。
 *
 * <p><b>生产禁用</b>：{@link #assertNotProduction()} 在 profile 含 prod 时直接启动失败，
 * 避免某个开关被误留在配置文件里带上去。这一条比文档管用。
 */
@Slf4j
@Component
public class FaultSwitch {

    /** 实验 1a：跳过 Redis Lua 闸门，让 DB 条件更新成为唯一闸门。 */
    @Value("${app.fault.skip-lua-gate:false}")
    private boolean skipLuaGate;

    /**
     * 实验 1b：跳过 DB 的 {@code owner_id IS NULL} 条件。
     *
     * <p>这是**故意制造超抢**的开关。单独关 Lua 不会超抢（DB 还挡着），
     * 必须两个都关才能复现，这本身就是「双闸设计有效」的证据。
     */
    @Value("${app.fault.skip-db-cas-guard:false}")
    private boolean skipDbCasGuard;

    /** 实验 2：跳过失败回滚，观察 Redis 占位与 DB 状态如何分叉。 */
    @Value("${app.fault.skip-release-rollback:false}")
    private boolean skipReleaseRollback;

    /** 实验 3：跳过幂等锁与结果缓存，观察同一次请求重复执行。 */
    @Value("${app.fault.skip-idempotent:false}")
    private boolean skipIdempotent;

    /**
     * 实验 2 专用：让 DB 条件更新恒定失败（0 行），用来制造「Redis 抢到、DB 没抢到」。
     *
     * <p>为什么需要人为制造：真实的 DB 冲突窗口只有 Lua 与 UPDATE 之间的几毫秒，
     * 压测里自然出现概率极低（实测 200 坐席抢 200 单，分叉 0 条）。
     * 但「回滚失效会怎样」必须有证据，所以把冲突概率拉到 100%——
     * 要让结论成立的不是概率，是代码路径。
     */
    @Value("${app.fault.fail-db-cas:false}")
    private boolean failDbCas;

    /** 实验 4：SLA 扫描退化为单分片，观察多实例下的重复扫描（惊群）。 */
    @Value("${app.fault.sla-single-shard:false}")
    private boolean slaSingleShard;

    private final String[] activeProfiles;

    public FaultSwitch(@Value("${spring.profiles.active:}") String profiles) {
        this.activeProfiles = profiles.split(",");
    }

    @PostConstruct
    void assertNotProduction() {
        for (String p : activeProfiles) {
            if ("prod".equals(p.trim()) && isAnyActive()) {
                throw new IllegalStateException(
                        "生产 profile 下检测到故障注入开关被打开，拒绝启动。"
                                + "请检查 app.fault.* 配置——这些开关只能用于炸点复现实验。");
            }
        }
        if (isAnyActive()) {
            log.warn("⚠ 故障注入已启用：{}。当前结果不能作为性能基线，只能用于对照实验。",
                    describeActive());
        }
    }

    public boolean isAnyActive() {
        return skipLuaGate || skipDbCasGuard || skipReleaseRollback || skipIdempotent
                || slaSingleShard || failDbCas;
    }

    /** 给健康检查/报告用：一眼看出这次跑的是哪组实验。 */
    public String describeActive() {
        StringBuilder sb = new StringBuilder();
        if (skipLuaGate) {
            sb.append("skip-lua-gate ");
        }
        if (skipDbCasGuard) {
            sb.append("skip-db-cas-guard ");
        }
        if (skipReleaseRollback) {
            sb.append("skip-release-rollback ");
        }
        if (skipIdempotent) {
            sb.append("skip-idempotent ");
        }
        if (failDbCas) {
            sb.append("fail-db-cas ");
        }
        if (slaSingleShard) {
            sb.append("sla-single-shard ");
        }
        return sb.length() == 0 ? "none" : sb.toString().trim();
    }

    public boolean skipLuaGate() {
        return skipLuaGate;
    }

    public boolean skipDbCasGuard() {
        return skipDbCasGuard;
    }

    public boolean skipReleaseRollback() {
        return skipReleaseRollback;
    }

    public boolean skipIdempotent() {
        return skipIdempotent;
    }

    public boolean failDbCas() {
        return failDbCas;
    }

    public boolean slaSingleShard() {
        return slaSingleShard;
    }
}