package com.flowgo.module.ticket.release;

import com.flowgo.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * RabbitMQ 死信 TTL 实现。
 *
 * <p>消息投到 delay 队列后不消费，等队列级 TTL 到期，由 Broker 转投到 release 队列，
 * 那边才有消费者。这是「延迟任务」的标准做法，不用轮询、不用扫表。
 *
 * <p>投递失败只记日志：单已经抢到了，缺的只是自动释放的保障。
 * 如果把 MQ 投递当成抢单的前置条件，Broker 抖一下就是抢单不可用——
 * 次要依赖被提升成关键路径，是这类系统最常见的架构错误。
 */
@Component
@ConditionalOnProperty(name = "app.release.broker", havingValue = "rabbit", matchIfMissing = true)
public class RabbitReleaseScheduler implements ReleaseScheduler {

    private static final Logger log = LoggerFactory.getLogger(RabbitReleaseScheduler.class);

    private final RabbitTemplate rabbitTemplate;

    public RabbitReleaseScheduler(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Override
    public void schedule(long ticketId, long agentId, Duration delay) {
        try {
            rabbitTemplate.convertAndSend(RabbitConfig.GRAB_EXCHANGE, RabbitConfig.GRAB_DELAY_KEY,
                    Map.of("ticketId", ticketId, "agentId", agentId));
        } catch (RuntimeException ex) {
            log.error("投递延迟释放消息失败，ticketId={}，将由 SLA 扫描兜底", ticketId, ex);
        }
    }
}