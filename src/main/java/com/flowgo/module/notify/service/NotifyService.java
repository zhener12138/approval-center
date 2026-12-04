package com.flowgo.module.notify.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.flowgo.module.notify.entity.NotifyMessage;
import com.flowgo.module.notify.mapper.NotifyMessageMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

/**
 * 站内信服务。
 *
 * <p>顺序是「先落库，事务提交后再推送」：如果先推 WebSocket 再落库，
 * 客户端点开消息时库里还没有这条记录，会 404；如果推送失败就回滚事务，
 * 那一条推送超时会把整笔业务操作连带回滚，代价完全不对等。
 * 所以推送失败只记日志——消息本来就在库里，用户下次进页面还能看到。
 */
@Service
public class NotifyService {

    private static final Logger log = LoggerFactory.getLogger(NotifyService.class);

    private final NotifyMessageMapper mapper;
    private final SimpMessagingTemplate messagingTemplate;

    public NotifyService(NotifyMessageMapper mapper, SimpMessagingTemplate messagingTemplate) {
        this.mapper = mapper;
        this.messagingTemplate = messagingTemplate;
    }

    @Transactional(rollbackFor = Exception.class)
    public void send(long userId, String title, String content) {
        NotifyMessage msg = new NotifyMessage();
        msg.setUserId(userId);
        msg.setChannel(NotifyMessage.CHANNEL_INBOX);
        msg.setTitle(title);
        msg.setContent(content);
        msg.setStatus(NotifyMessage.STATUS_UNREAD);
        mapper.insert(msg);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    push(userId, title);
                }
            });
        } else {
            push(userId, title);
        }
    }

    private void push(long userId, String title) {
        try {
            messagingTemplate.convertAndSendToUser(String.valueOf(userId), "/queue/notify", title);
        } catch (RuntimeException ex) {
            // 推送是尽力而为：没有 WebSocket 连接、推送服务抖动都不该影响业务
            log.warn("站内信推送失败 userId={}, title={}", userId, title, ex);
        }
    }

    public List<NotifyMessage> list(long userId, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<NotifyMessage>()
                .eq(NotifyMessage::getUserId, userId)
                .orderByDesc(NotifyMessage::getId)
                .last("LIMIT " + Math.min(limit, 100)));
    }

    public int unreadCount(long userId) {
        return mapper.countUnread(userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public int markAllRead(long userId) {
        return mapper.markAllRead(userId);
    }
}