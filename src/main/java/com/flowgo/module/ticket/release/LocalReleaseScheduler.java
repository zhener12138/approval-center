package com.flowgo.module.ticket.release;

import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.mapper.TicketMapper;
import com.flowgo.module.ticket.service.GrabService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 进程内定时器实现，用于没有 RabbitMQ 的本地/测试环境。
 *
 * <h3>它和 Rabbit 版的真实差距（面试必须主动说）</h3>
 * <ul>
 *   <li>进程重启 → 内存里的待释放任务全部丢失。Rabbit 版不会。</li>
 *   <li>多实例部署时每个实例只知道自己安排的那批，不共享。Rabbit 版是 Broker 统一计时。</li>
 * </ul>
 * 两条差距都由 SLA 扫描兜底：它每 60 秒扫 grab_expire_at 过期的单，
 * 所以最坏情况是「本应 15 分钟释放，实际 15 分 60 秒释放」，不会永久卡住。
 *
 * <p>dropping 不掉正确性：到期回调仍然先查 status=3 AND owner_id 匹配 AND grab_expire_at<=now，
 * 三条必须同时成立才释放——和 MQ 消费者用同一套判断，消息只是提醒不是判决。
 */
@Component
@ConditionalOnProperty(name = "app.release.broker", havingValue = "local")
public class LocalReleaseScheduler implements ReleaseScheduler {

    private static final Logger log = LoggerFactory.getLogger(LocalReleaseScheduler.class);

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "local-release-timer");
        t.setDaemon(true);
        return t;
    });

    private final TicketMapper ticketMapper;
    private final ObjectProvider<GrabService> grabServiceProvider;

    public LocalReleaseScheduler(TicketMapper ticketMapper, ObjectProvider<GrabService> grabServiceProvider) {
        this.ticketMapper = ticketMapper;
        this.grabServiceProvider = grabServiceProvider;
    }

    @Override
    public void schedule(long ticketId, long agentId, Duration delay) {
        try {
            timer.schedule(() -> fire(ticketId, agentId), delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RuntimeException ex) {
            log.error("安排本地释放任务失败，ticketId={}", ticketId, ex);
        }
    }

    private void fire(long ticketId, long agentId) {
        try {
            Ticket ticket = ticketMapper.selectExpiredGrab(ticketId, agentId, LocalDateTime.now());
            if (ticket == null) {
                return;
            }
            GrabService grabService = grabServiceProvider.getObject();
            boolean released = grabService.release(ticketId, agentId);
            log.info("本地定时器释放 ticketId={}, agentId={}, released={}", ticketId, agentId, released);
        } catch (RuntimeException ex) {
            log.error("本地定时器释放失败，ticketId={}，由 SLA 扫描兜底", ticketId, ex);
        }
    }

    @PreDestroy
    public void shutdown() {
        timer.shutdownNow();
    }
}