package com.flowgo.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 统一响应包装。
 *
 * <p>code 用业务码而不是 HTTP 状态码的镜像：HTTP 状态码表达"请求有没有被正确理解"，
 * 业务码表达"业务规则允许不允许"。把两者混成一个字段，前端就分不清
 * "网络挂了" 和 "你没权限批这张单"。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record Result<T>(int code, String message, T data, String traceId) {

    public static <T> Result<T> ok(T data) {
        return new Result<>(0, "ok", data, TraceContext.currentTraceId());
    }

    public static Result<Void> ok() {
        return new Result<>(0, "ok", null, TraceContext.currentTraceId());
    }

    public static <T> Result<T> fail(ErrorCode errorCode, String message) {
        return new Result<>(errorCode.code(), message, null, TraceContext.currentTraceId());
    }
    /** 业务枚举自带的码直接透出：抢单等高频失败路径用，避免为每次失败构造 ErrorCode。 */
    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null, TraceContext.currentTraceId());
    }
}
