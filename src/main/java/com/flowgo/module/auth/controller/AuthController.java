package com.flowgo.module.auth.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.auth.dto.LoginRequest;
import com.flowgo.module.auth.service.AuthService;
import com.flowgo.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flowgo.security.UserPrincipal;
import java.util.Map;

/** 认证入口。 */
@Tag(name = "认证", description = "登录、当前用户")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @Operation(summary = "登录")
    @PostMapping("/login")
    public Result<AuthService.LoginResult> login(@Valid @RequestBody LoginRequest req) {
        return Result.ok(authService.login(req.username(), req.password()));
    }

    @Operation(summary = "当前登录用户")
    @GetMapping("/me")
    public Result<Map<String, Object>> me(@AuthenticationPrincipal UserPrincipal principal) {
        if (principal == null) {
            return Result.fail(com.flowgo.common.api.ErrorCode.UNAUTHORIZED, "未登录");
        }
        return Result.ok(Map.of(
                "userId", principal.userId(),
                "deptId", principal.deptId(),
                "permissions", principal.permissions()));
    }

    /**
     * 登出。
     *
     * <p>JWT 是无状态的，服务端没有会话可销毁，所以这个接口只做一件事：
     * 告诉客户端「你可以把 token 删了」。**不假装服务端让 token 失效**——
     * 真要立刻失效需要引入黑名单（Redis），那是额外的成本与可用性风险。
     * 当前 token TTL 是 2 小时，对内部系统足够。
     */
    @Operation(summary = "登出（客户端丢弃 token 即可）")
    @PostMapping("/logout")
    public Result<Void> logout() {
        return Result.ok(null);
    }
}