package com.flowgo.config;

import com.flowgo.module.ticket.grab.GrabRecordMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 线程池隔离。
 *
 * <p>两个池刻意分开，因为它们的失败模式完全不同：
 * <ul>
 *   <li><b>grabRecordPool</b>：抢单尝试记录落库。它是**非关键路径**——
 *       记录丢了只影响统计，不影响用户是否抢到。队列满了就丢弃并打点，
 *       绝不能反压到抢单主链路。</li>
 *   <li><b>notifyPool</b>：站内信 + WebSocket 推送。它是**可延迟路径**——
 *       晚 2 秒送达没问题，但积压会让人以为系统卡了。</li>
 * </ul>
 *
 * <p>如果合成一个池，某天通知推送因为 WebSocket 连接数爆炸而堵住，
 * 抢单记录会跟着堵，然后调用线程（Tomcat 工作线程）被占住，
 * 整个服务假死。这就是"一个池被打满导致全站不可用"的典型事故，
 * 隔离是唯一的解法。
 */
@Configuration
public class AsyncConfig {

    private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class);

    public static final String GRAB_RECORD_EXECUTOR = "grabRecordExecutor";
    public static final String NOTIFY_EXECUTOR = "notifyExecutor";

    private final GrabRecordMetrics grabRecordMetrics;

    public AsyncConfig(GrabRecordMetrics grabRecordMetrics) {
        this.grabRecordMetrics = grabRecordMetrics;
    }

    @Bean(GRAB_RECORD_EXECUTOR)
    public ThreadPoolTaskExecutor grabRecordExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(2000);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("grab-rec-");
        // 满了直接丢弃，不阻塞调用方——但必须留下痕迹。
        // 原来用 ThreadPoolExecutor.DiscardPolicy：它丢弃时既不抛异常也不打日志，
        // 压测少了四万多条记录却一片安静。DiscardPolicy 不是「静默失败」的借口，
        // 观测数据被丢这件事本身就是需要被观测的。
        executor.setRejectedExecutionHandler(countingDiscard());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    /**
     * 丢弃即计数 + 限频告警。
     *
     * <p>不限频会怎样：800 并发下每秒可能丢上千条，日志自己就成了新的故障源。
     * 所以每丢 1000 条才 warn 一次，并带上累计丢弃数。
     */
    private RejectedExecutionHandler countingDiscard() {
        AtomicLong lastLogged = new AtomicLong();
        return (task, executor) -> {
            grabRecordMetrics.markDropped();
            long droppedNow = grabRecordMetrics.dropped();
            if (droppedNow - lastLogged.get() >= 1000) {
                lastLogged.set(droppedNow);
                log.warn("抢单记录队列已满，累计丢弃 {} 条（提交 {}，落库 {}）。"
                        + "统计口径需按提交数修正，不能直接用 ticket_grab_record 的条数",
                        droppedNow, grabRecordMetrics.submitted(), grabRecordMetrics.persisted());
            }
        };
    }

    @Bean(NOTIFY_EXECUTOR)
    public ThreadPoolTaskExecutor notifyExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(5000);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("notify-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
