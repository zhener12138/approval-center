package com.flowgo.module.notify.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.notify.entity.NotifyMessage;
import com.flowgo.module.notify.service.NotifyService;
import com.flowgo.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 站内信接口。 */
@Tag(name = "通知", description = "站内信列表、未读数、全部已读")
@RestController
@RequestMapping("/api/v1/notify")
public class NotifyController {

    private final NotifyService notifyService;

    public NotifyController(NotifyService notifyService) {
        this.notifyService = notifyService;
    }

    @Operation(summary = "我的消息")
    @GetMapping("/messages")
    public Result<List<NotifyMessage>> messages(@RequestParam(defaultValue = "20") int limit) {
        return Result.ok(notifyService.list(CurrentUser.id(), limit));
    }

    @Operation(summary = "未读数")
    @GetMapping("/unread")
    public Result<Map<String, Object>> unread() {
        return Result.ok(Map.of("count", notifyService.unreadCount(CurrentUser.id())));
    }

    @Operation(summary = "全部标为已读")
    @PostMapping("/read-all")
    public Result<Map<String, Object>> readAll() {
        return Result.ok(Map.of("updated", notifyService.markAllRead(CurrentUser.id())));
    }
}