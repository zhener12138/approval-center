package com.flowgo.common.api;

/**
 * 当前请求的 traceId。
 *
 * <p>用 ThreadLocal 而不是把 traceId 一路当参数传：后者会让每个 Service 方法签名
 * 都多一个跟业务无关的参数，而日志、审计、错误响应都要用它。
 * 代价是必须显式清理（见 TraceIdFilter 的 finally），否则线程池复用会串号。
 */
public final class TraceContext {

    private static final ThreadLocal<String> HOLDER = new ThreadLocal<>();

    private TraceContext() {
    }

    public static void set(String traceId) {
        HOLDER.set(traceId);
    }

    public static String currentTraceId() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
