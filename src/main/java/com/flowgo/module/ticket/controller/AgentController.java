package com.flowgo.module.ticket.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.service.AgentResolver;
import com.flowgo.module.ticket.service.DispatchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 坐席状态与派单接口。 */
@Tag(name = "坐席", description = "上下线、手动触发派单")
@RestController
@RequestMapping("/api/v1/agents")
public class AgentController {

    private final DispatchService dispatchService;
    private final AgentResolver agentResolver;

    public AgentController(DispatchService dispatchService, AgentResolver agentResolver) {
        this.dispatchService = dispatchService;
        this.agentResolver = agentResolver;
    }

    @Operation(summary = "当前坐席信息")
    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Agent agent = agentResolver.requireCurrentAgent();
        return Result.ok(Map.of(
                "agentId", agent.getId(),
                "poolId", agent.getPoolId(),
                "status", agent.getStatus(),
                "maxConcurrent", agent.getMaxConcurrent(),
                "currentLoad", agent.getCurrentLoad()));
    }

    /**
     * 手动触发一次派单。
     *
     * <p>线上不该有这个东西——派单由定时任务负责。保留它是为了
     * 演示和联调时不用等 10 秒，也方便在炸点实验里精确控制时机。
     * 生产环境应当用权限点把它关掉，此处不假装已经做了。
     */
    @Operation(summary = "手动触发派单（调试用）")
    @PostMapping("/dispatch")
    public Result<Void> dispatch() {
        dispatchService.autoDispatch();
        return Result.ok(null);
    }
}