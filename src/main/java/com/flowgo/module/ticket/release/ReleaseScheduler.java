package com.flowgo.module.ticket.release;

import java.time.Duration;

/**
 * 延迟释放调度器：抢到单后过一段时间没开工，就把单放回池子。
 *
 * <h3>为什么抽这层接口</h3>
 * 生产实现是 RabbitMQ 死信 TTL（多实例共享、Broker 承担计时）。
 * 但本地开发机不一定有 Broker，而「抢单」这条主链路不该被一个次要依赖拖住。
 * 抽出接口后：核心服务只依赖「到点了叫我」这个契约，
 * 用 Rabbit 还是用进程内定时器是装配问题，不是业务问题。
 *
 * <p>注意：两种实现的可靠性不同。Rabbit 版跨实例、重启不丢；
 * 本地版只在本进程内存里，重启即丢（靠 SLA 扫描兜底）。这个差异写在实现类的注释里，不藏。
 */
public interface ReleaseScheduler {

    /** 安排一次"到期释放"。失败不抛异常：释放保障是次要路径，SLA 扫描会兜底。 */
    void schedule(long ticketId, long agentId, Duration delay);
}