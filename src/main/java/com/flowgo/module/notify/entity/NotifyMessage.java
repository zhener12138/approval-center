package com.flowgo.module.notify.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 站内信。写库即「已投递」，WebSocket 推送失败不影响这条消息存在。 */
@Data
@TableName("notify_message")
public class NotifyMessage {

    public static final int CHANNEL_INBOX = 1;
    public static final int CHANNEL_EMAIL = 2;

    public static final int STATUS_UNREAD = 0;
    public static final int STATUS_READ = 1;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Integer channel;
    private String title;
    private String content;
    private Integer status;
    private LocalDateTime createdAt;
}