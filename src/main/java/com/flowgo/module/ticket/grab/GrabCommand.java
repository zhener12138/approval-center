package com.flowgo.module.ticket.grab;

/**
 * 一次抢单请求的入参。
 *
 * <p>{@code requestId} 是幂等键，由客户端生成（推荐 UUID）。
 * 要求客户端提供而不是服务端生成，是因为"重试"这个动作只有客户端知道：
 * 用户手抖点了两次，两次请求在服务端看是两个独立请求，
 * 只有客户端能告诉服务端"这其实是同一次操作"。
 *
 * <p>{@code traceId} 从 TraceContext 取，贯穿 Redis 占位、DB 写入、
 * 异步记录三层，是排查"这张单为什么抢失败"的唯一线索。
 */
public record GrabCommand(long ticketId, long agentId, long tenantId, String requestId) {
}
