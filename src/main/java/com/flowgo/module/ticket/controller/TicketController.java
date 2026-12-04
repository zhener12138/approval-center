package com.flowgo.module.ticket.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.flowgo.common.api.Result;
import com.flowgo.module.ticket.dto.CreateTicketRequest;
import com.flowgo.module.ticket.dto.TicketQuery;
import com.flowgo.module.ticket.dto.TicketView;
import com.flowgo.module.ticket.entity.TicketComment;
import com.flowgo.module.ticket.entity.TicketEvent;
import com.flowgo.module.ticket.service.AgentResolver;
import com.flowgo.module.ticket.service.TicketService;
import com.flowgo.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 工单管理接口。 */
@Tag(name = "工单", description = "建单、查询、提交审核、关闭")
@RestController
@RequestMapping("/api/v1/tickets")
public class TicketController {

    private final TicketService ticketService;
    private final AgentResolver agentResolver;
    private final long defaultTenantId;

    public TicketController(TicketService ticketService, AgentResolver agentResolver,
                            @Value("${app.tenant.default-id:1}") long defaultTenantId) {
        this.ticketService = ticketService;
        this.agentResolver = agentResolver;
        this.defaultTenantId = defaultTenantId;
    }

    @Operation(summary = "创建工单")
    @PostMapping
    public Result<TicketView> create(@Valid @RequestBody CreateTicketRequest req) {
        return Result.ok(ticketService.create(req, defaultTenantId, CurrentUser.id()));
    }

    @Operation(summary = "工单分页列表")
    @GetMapping
    public Result<Page<TicketView>> page(@RequestParam(required = false) Integer status,
                                         @RequestParam(required = false) Long poolId,
                                         @RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) Boolean mineOnly,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        TicketQuery query = new TicketQuery(status, poolId, keyword, mineOnly);
        return Result.ok(ticketService.page(query, page, size, agentResolver.currentAgentIdOrNull()));
    }

    @Operation(summary = "工单详情")
    @GetMapping("/{id}")
    public Result<TicketView> detail(@PathVariable long id) {
        return Result.ok(ticketService.detail(id));
    }

    @Operation(summary = "工单时间线")
    @GetMapping("/{id}/timeline")
    public Result<List<TicketEvent>> timeline(@PathVariable long id) {
        return Result.ok(ticketService.timeline(id));
    }

    @Operation(summary = "提交审核")
    @PostMapping("/{id}/submit-review")
    public Result<Void> submitReview(@PathVariable long id) {
        ticketService.submitReview(id, agentResolver.requireCurrentAgent().getId());
        return Result.ok(null);
    }

    @Operation(summary = "关闭工单")
    @PostMapping("/{id}/close")
    public Result<Void> close(@PathVariable long id) {
        ticketService.close(id, CurrentUser.id());
        return Result.ok(null);
    }

    @Operation(summary = "转派工单给其他坐席")
    @PostMapping("/{id}/transfer")
    public Result<Void> transfer(@PathVariable long id, @RequestBody TransferRequest req) {
        ticketService.transfer(id, agentResolver.requireCurrentAgent().getId(), req.toAgentId());
        return Result.ok(null);
    }

    @Operation(summary = "追加工单回复（internal=true 为内部备注，客户不可见）")
    @PostMapping("/{id}/comments")
    public Result<TicketComment> comment(@PathVariable long id, @RequestBody CommentRequest req) {
        return Result.ok(ticketService.comment(id, CurrentUser.id(), req.content(), req.internal()));
    }

    @Operation(summary = "工单回复列表（客户视角看不到内部备注）")
    @GetMapping("/{id}/comments")
    public Result<List<TicketComment>> comments(@PathVariable long id,
                                                @RequestParam(defaultValue = "false") boolean withInternal) {
        return Result.ok(ticketService.comments(id, withInternal));
    }

    /** 转派目标。只传 toAgentId，fromAgentId 从登录态推导——客户端传「谁转给谁」等于允许伪造。 */
    public record TransferRequest(long toAgentId) {
    }

    public record CommentRequest(String content, boolean internal) {
    }
}