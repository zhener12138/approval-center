package com.flowgo.common.api;

/**
 * 业务错误码。
 *
 * <p>分段约定：1xxx 认证授权、2xxx 参数与状态、3xxx 流程引擎、4xxx 基础设施。
 * 分段的意义在于：前端可以只按千位判断该跳登录页还是弹提示，
 * 而不用维护一张包含上百个码的映射表。
 */
public enum ErrorCode {
    // 1xxx 认证与授权
    UNAUTHORIZED(1001),
    FORBIDDEN(1003),
    TOKEN_EXPIRED(1002),

    // 2xxx 参数与状态
    BAD_REQUEST(2001),
    NOT_FOUND(2002),
    CONFLICT(2003),
    STATE_CONFLICT(2004),

    // 3xxx 流程引擎
    FLOW_DEF_INVALID(3001),
    TASK_NOT_ASSIGNEE(3002),
    TASK_ALREADY_FINISHED(3003),
    INSTANCE_NOT_ACTIVE(3004),
    NODE_NO_APPROVER(3005),

    // 4xxx 基础设施
    INTERNAL_ERROR(4001),
    DOWNSTREAM_UNAVAILABLE(4002);

    private final int code;

    ErrorCode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }
}
