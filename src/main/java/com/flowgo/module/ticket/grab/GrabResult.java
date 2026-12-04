package com.flowgo.module.ticket.grab;

import com.flowgo.common.api.ErrorCode;

/**
 * 抢单结果。
 *
 * <p>把"结果"做成枚举而不是直接抛异常，是因为**抢单失败是正常业务**，
 * 不是错误。800 人抢 50 张单，750 次失败是预期行为。
 * 如果失败抛异常，一次压测下来要构造 750×N 个异常对象并填栈，
 * JVM 的栈填充开销会污染压测数据——你测到的是异常构造速度，不是抢单速度。
 *
 * <p>每种结果都对应一个明确的错误码，前端可以据此决定展示什么：
 * "已被抢"刷新列表、"超上限"提示处理完再接、"离线"跳去改状态。
 */
public enum GrabResult {

    /** 抢到了。 */
    SUCCESS(0, "抢单成功"),

    /** 已被他人抢走（Redis 或 DB 任一道闸判定失败）。 */
    ALREADY_TAKEN(2005, "手慢了，这张单已被抢走"),

    /** 坐席在办数已达上限。 */
    OVER_LIMIT(2006, "你的待办已达上限，请先处理完再抢"),

    /** 坐席不在线或处于忙碌态。 */
    AGENT_NOT_READY(2007, "你当前不在接单状态"),

    /** 工单状态不是"待抢"，可能已被派单或已关闭。 */
    TICKET_NOT_GRABBABLE(2008, "这张单当前不可抢"),

    /** 池容量已满。 */
    POOL_FULL(2009, "该工单池已满，请稍后再试"),

    /** 缺少幂等键。 */
    MISSING_REQUEST_ID(2010, "缺少 X-Request-Id 请求头"),

    /**
     * Redis 不可用，直接拒绝。
     *
     * <p>这是本项目的核心取舍：<b>不做 DB 降级</b>。800 坐席并发直连 DB
     * 会把连接池打满，等于把"缓存故障"升级成"数据库故障"，故障面更大。
     * 快速失败 + 明确错误码，让前端展示"系统繁忙"，比全站假死体面。
     */
    REDIS_UNAVAILABLE(4003, "系统繁忙，请稍后重试"),

    /** 数据库拒绝（CAS 影响行数为 0，或唯一约束冲突）。 */
    DB_REJECTED(2011, "抢单冲突，请刷新后重试");

    private final int code;
    private final String message;

    GrabResult(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int code() {
        return code;
    }

    public String message() {
        return message;
    }

    public boolean isSuccess() {
        return this == SUCCESS;
    }
}
