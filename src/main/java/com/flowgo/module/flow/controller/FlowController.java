package com.flowgo.module.flow.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.flow.entity.FlowTask;
import com.flowgo.module.flow.service.FlowService;
import com.flowgo.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 审批待办接口。 */
@Tag(name = "审批", description = "待办列表、通过、驳回")
@RestController
@RequestMapping("/api/v1/flows")
public class FlowController {

    private final FlowService flowService;

    public FlowController(FlowService flowService) {
        this.flowService = flowService;
    }

    public record DecisionRequest(String comment) {
    }

    @Operation(summary = "我的待办")
    @GetMapping("/todo")
    public Result<List<FlowTask>> todo() {
        return Result.ok(flowService.todoOf(CurrentUser.id()));
    }

    @Operation(summary = "通过")
    @PostMapping("/{taskId}/approve")
    public Result<Void> approve(@PathVariable long taskId, @RequestBody(required = false) DecisionRequest req) {
        flowService.approve(taskId, CurrentUser.id(), req == null ? null : req.comment());
        return Result.ok();
    }

    @Operation(summary = "驳回")
    @PostMapping("/{taskId}/reject")
    public Result<Void> reject(@PathVariable long taskId, @RequestBody(required = false) DecisionRequest req) {
        flowService.reject(taskId, CurrentUser.id(), req == null ? null : req.comment());
        return Result.ok();
    }
}