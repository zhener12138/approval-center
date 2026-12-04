package com.flowgo.module.ticket.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 抢单尝试记录——**成功也记，失败更要记**。
 *
 * <p>这张表是整个项目证据链的地基。压测报告里的每一个数字都从它聚合出来：
 * <ul>
 *   <li>成功率 = result=1 的条数 / 总条数</li>
 *   <li>"超抢"是否发生 = 同一 ticket_id 是否存在 &gt; 1 条 result=1</li>
 *   <li>坐席负载是否倾斜 = 按 agent_id 分组的成功数分布</li>
 * </ul>
 *
 * <p>只记成功的话，"关掉 Lua 闸会超抢"这个实验根本没法证明——
 * 你只能看到两次成功，看不到它们属于同一张单的两次尝试。
 *
 * <p>写入走独立线程池（见 AsyncConfig），丢弃也不影响主链路。
 */
@TableName("ticket_grab_record")
public class TicketGrabRecord {

    public static final int RESULT_SUCCESS = 1;
    public static final int RESULT_ALREADY_TAKEN = 2;
    public static final int RESULT_OVER_LIMIT = 3;
    public static final int RESULT_AGENT_OFFLINE = 4;
    public static final int RESULT_POOL_FULL = 5;
    /** 真正的 DB 条件更新失败：Redis 抢到了，库里 owner_id 已不是 NULL。 */
    public static final int RESULT_DB_REJECTED = 6;
    /**
     * 工单已不可抢（前置校验就挡掉了）。
     *
     * <p>压测时这个值会很大，且是<b>预期</b>的：5000 张单在 18 秒内被抢完，
     * 之后 800 个坐席继续点，全部落到这里。把它和 DB_REJECTED 混在一起，
     * 压测报告会得出「DB 写入失败两万多次」的错误结论——第一版就是这么错的。
     */
    public static final int RESULT_NOT_GRABBABLE = 7;
    /** Redis 不可用，直接拒绝（不做 DB 降级）。 */
    public static final int RESULT_REDIS_UNAVAILABLE = 8;
    /** 缺少 X-Request-Id 等客户端错误。理论上进不了 service，留着是为了让 switch 穷举。 */
    public static final int RESULT_BAD_REQUEST = 9;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ticketId;

    private Long agentId;

    private Integer result;

    /** 从进入 service 到返回的耗时，用于定位"慢在 Redis 还是 DB"。 */
    private Integer costMs;

    private String traceId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTicketId() { return ticketId; }
    public void setTicketId(Long ticketId) { this.ticketId = ticketId; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public Integer getResult() { return result; }
    public void setResult(Integer result) { this.result = result; }
    public Integer getCostMs() { return costMs; }
    public void setCostMs(Integer costMs) { this.costMs = costMs; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
