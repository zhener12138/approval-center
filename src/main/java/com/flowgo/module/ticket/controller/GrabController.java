package com.flowgo.module.ticket.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.grab.GrabCommand;
import com.flowgo.module.ticket.grab.GrabResult;
import com.flowgo.module.ticket.service.AgentResolver;
import com.flowgo.module.ticket.service.GrabService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 抢单接口。
 *
 * <h3>为什么 X-Request-Id 是必填而不是可选</h3>
 * 幂等键如果是「服务端生成」，那它挡不住任何重复——客户端重试时服务端会生成新键。
 * 幂等的前提是<b>同一次用户意图携带同一个键</b>，这只有客户端做得到。
 * 所以这里强制要求请求头，缺了直接返回 2010，而不是「没传就当作新请求」
 * ——后者等于幂等永远不生效，但看起来一切正常。
 */
@Tag(name = "抢单", description = "并发抢单核心接口")
@RestController
@RequestMapping("/api/v1/tickets")
public class GrabController {

    private static final Logger log = LoggerFactory.getLogger(GrabController.class);

    private final GrabService grabService;
    private final AgentResolver agentResolver;
    private final long defaultTenantId;

    public GrabController(GrabService grabService, AgentResolver agentResolver,
                          @Value("${app.tenant.default-id:1}") long defaultTenantId) {
        this.grabService = grabService;
        this.agentResolver = agentResolver;
        this.defaultTenantId = defaultTenantId;
    }

    @Operation(summary = "抢单", description = "必须携带 X-Request-Id 请求头作为幂等键")
    @PostMapping("/{ticketId}/grab")
    public Result<Map<String, Object>> grab(@PathVariable long ticketId,
                                            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                            HttpServletRequest http) {
        if (requestId == null || requestId.isBlank()) {
            return Result.fail(GrabResult.MISSING_REQUEST_ID.code(),
                    GrabResult.MISSING_REQUEST_ID.message());
        }

        Agent agent = agentResolver.requireCurrentAgent();
        GrabResult result = grabService.grab(
                new GrabCommand(ticketId, agent.getId(), defaultTenantId, requestId));

        if (result.isSuccess()) {
            return Result.ok(Map.of("ticketId", ticketId, "agentId", agent.getId()));
        }
        // 抢单失败是正常业务结果，用 HTTP 200 + 业务码返回。
        // 用 4xx/5xx 会让前端和监控都误以为系统出错——800 抢 50，
        // 750 次「已被抢」是预期行为，不是故障。
        return Result.fail(result.code(), result.message());
    }

    /** 主动退回工单池（坐席自己放弃）。 */
    @Operation(summary = "退回工单池")
    @PostMapping("/{ticketId}/release")
    public Result<Map<String, Object>> release(@PathVariable long ticketId) {
        Agent agent = agentResolver.requireCurrentAgent();
        boolean ok = grabService.release(ticketId, agent.getId());
        if (!ok) {
            return Result.fail(GrabResult.TICKET_NOT_GRABBABLE.code(), "工单不在你名下或状态已变化");
        }
        return Result.ok(Map.of("ticketId", ticketId, "released", true));
    }
}