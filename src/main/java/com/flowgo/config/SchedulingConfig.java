package com.flowgo.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * 定时任务专用线程池。
 *
 * <h3>为什么必须显式声明</h3>
 * 本项目用 {@code @EnableWebSocketMessageBroker} 开启 STOMP。Spring 的
 * WebSocket 配置在没有其它 TaskScheduler 时会自己注册一个名为
 * {@code messageBrokerTaskScheduler} 的调度器，而 {@code @Scheduled} 的默认
 * 解析规则是「容器里有 TaskScheduler 就用它」——于是 SLA 扫描、派单、
 * 抢单记录刷盘全部跑在 WebSocket 心跳那个池里。
 *
 * <p>实测证据：SlaScanner 的日志线程名是 {@code [MessageBroker-9]} 而不是
 * {@code [scheduling-1]}。后果是双向的：
 * <ul>
 *   <li>WebSocket 推送堵塞时，SLA 扫描跟着停摆；</li>
 *   <li>批量刷盘占住线程时，WebSocket 心跳延迟、客户端开始重连。</li>
 * </ul>
 * 两者都不是关键路径该互相牵连的关系，所以这里把定时任务隔离出来。
 *
 * <p>池大小 4：当前定时任务共 4 个（派单 10s、SLA 60s、负载对账 120s、
 * 抢单记录刷盘 200ms）。刷盘是高频短任务，其余是低频长任务。
 * 用 ScheduledThreadPool 而不是 fixed pool，是因为任务之间不能互相顶掉——
 * 宁可排队也不能让 SLA 扫描被刷盘挤掉。
 */
@Configuration
public class SchedulingConfig implements SchedulingConfigurer {

    public static final String TASK_SCHEDULER = "taskScheduler";

    @Bean(name = TASK_SCHEDULER)
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("flowgo-sched-");
        // 关停时等待在跑的任务结束，避免抢单记录刷盘被打断丢一批
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(15);
        scheduler.setErrorHandler(t -> {
            // 定时任务抛异常不能静默：默认行为是打日志，这里保证至少不吞掉
            org.slf4j.LoggerFactory.getLogger(SchedulingConfig.class)
                    .error("定时任务执行失败", t);
        });
        return scheduler;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.setTaskScheduler(taskScheduler());
    }
}