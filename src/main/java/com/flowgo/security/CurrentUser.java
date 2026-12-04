package com.flowgo.security;

import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 从 SecurityContext 取当前用户。
 *
 * <p>单独封一层，是为了让 Service 层不必依赖 SecurityContextHolder——
 * 那样写单测时每个用例都得先手工搭一个 SecurityContext。
 * Service 只依赖这个静态入口，测试里用 {@link #setForTest} 注入即可。
 */
public final class CurrentUser {

    private static final ThreadLocal<UserPrincipal> OVERRIDE = new ThreadLocal<>();

    private CurrentUser() {
    }

    public static UserPrincipal get() {
        UserPrincipal override = OVERRIDE.get();
        if (override != null) {
            return override;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof UserPrincipal principal) {
            return principal;
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "未登录");
    }

    public static long id() {
        return get().userId();
    }

    public static long deptId() {
        return get().deptId();
    }

    /** 仅测试使用：绕过 Spring Security 上下文。 */
    public static void setForTest(UserPrincipal principal) {
        OVERRIDE.set(principal);
    }

    public static void clearForTest() {
        OVERRIDE.remove();
    }
}
