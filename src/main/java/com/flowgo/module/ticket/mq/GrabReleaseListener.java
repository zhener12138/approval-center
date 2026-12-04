package com.flowgo.module.ticket.mq;

import com.flowgo.config.RabbitConfig;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.mapper.TicketMapper;
import com.flowgo.module.ticket.service.GrabService;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 消费「15 分钟到期」消息，把未开工的工单释放回池。
 *
 * <h3>为什么消费者必须再查一次数据库</h3>
 * 消息发出到被消费之间，工单状态可能已经变了：坐席开工了、主管手动改派了、客户撤单了。
 * 任何「收到消息就当过期」的实现都会误释放——把正在处理的单抢回去，客户会收到两份回复。
 *
 * <p>所以这里的逻辑是：<b>消息只是提醒，不是判决</b>。真正的判断条件是
 * status = 3 AND owner_id = 消息里的坐席 AND grab_expire_at &lt;= now 三条同时成立。
 * 少任何一条都不释放。
 *
 * <h3>为什么用 MANUAL ack</h3>
 * application.yml 里配了 acknowledge-mode: manual。自动 ack 会在方法抛异常时
 * 也确认消费，消息直接丢失。手工 ack 让我们能把「处理成功」和「处理失败」区分开：
 * 业务性失败（数据已变）→ ack，不重试；基础设施失败（DB 连不上）→ nack 并重回队列。
 */
@Component
@ConditionalOnProperty(name = "app.release.broker", havingValue = "rabbit", matchIfMissing = true)
public class GrabReleaseListener {

    private static final Logger log = LoggerFactory.getLogger(GrabReleaseListener.class);

    private final TicketMapper ticketMapper;
    private final GrabService grabService;

    public GrabReleaseListener(TicketMapper ticketMapper, GrabService grabService) {
        this.ticketMapper = ticketMapper;
        this.grabService = grabService;
    }

    @RabbitListener(queues = RabbitConfig.GRAB_RELEASE_QUEUE)
    public void onReleaseDue(Map<String, Object> payload, Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();

        long ticketId;
        long agentId;
        try {
            ticketId = Long.parseLong(String.valueOf(payload.get("ticketId")));
            agentId = Long.parseLong(String.valueOf(payload.get("agentId")));
        } catch (RuntimeException ex) {
            // 消息体坏了，重试一万次也不会变好。ack 掉，记日志人工排查。
            log.error("释放消息格式非法，丢弃。payload={}", payload, ex);
            channel.basicAck(deliveryTag, false);
            return;
        }

        try {
            Ticket ticket = ticketMapper.selectExpiredGrab(ticketId, agentId, LocalDateTime.now());
            if (ticket == null) {
                // 三种可能：已开工 / 已被释放 / 已被转派。都属于「不该再动」。
                log.debug("释放条件不成立，跳过。ticketId={}, agentId={}", ticketId, agentId);
                channel.basicAck(deliveryTag, false);
                return;
            }

            boolean released = grabService.release(ticketId, agentId);
            log.info("超时自动释放 ticketId={}, agentId={}, released={}", ticketId, agentId, released);
            channel.basicAck(deliveryTag, false);
        } catch (RuntimeException ex) {
            // 基础设施失败（DB 抖动）：重回队列稍后重试。
            // requeue=true 有无限重投的风险，但这里的释放操作是幂等的
            // （条件不成立就跳过），重投几次不会出事。
            log.error("处理释放消息失败，重回队列。ticketId={}", ticketId, ex);
            channel.basicNack(deliveryTag, false, true);
        }
    }
}