package com.flowgo.module.ticket.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.LocalDateTime;

/**
 * 坐席（客服 / 处理人）。
 *
 * <p><b>为什么 currentLoad 存两份</b>：Redis 的 `agent:{id}:load` 是实时值，
 * 用于抢单闸门判断（快、原子）；这一列是冗余值，只回答两个问题：
 * ①Redis 全挂时的兜底展示（管理页面上不能显示"未知"）
 * ②对账——定时任务比对 Redis 与 DB 的差值，两边的漂移本身就是告警信号。
 *
 * <p>两边的数字**允许短时间不一致**，一致性靠对账收敛，不靠强同步。
 * 强同步（每抢一次单都写 DB）会让抢单从 1 次 Redis 调用变成 1 次 Redis + 1 次 DB，
 * 在 2000 QPS 下这笔账算不过来。
 */
@TableName("agent")
public class Agent {

    public static final int STATUS_OFFLINE = 0;
    public static final int STATUS_ONLINE = 1;
    public static final int STATUS_BUSY = 2;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long poolId;

    /** 0 离线 1 在线 2 忙碌。只有 1 能抢单。 */
    private Integer status;

    /** 同时在办上限。默认 5。 */
    private Integer maxConcurrent;

    private Integer currentLoad;

    @Version
    private Long version;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getPoolId() { return poolId; }
    public void setPoolId(Long poolId) { this.poolId = poolId; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Integer getMaxConcurrent() { return maxConcurrent; }
    public void setMaxConcurrent(Integer maxConcurrent) { this.maxConcurrent = maxConcurrent; }
    public Integer getCurrentLoad() { return currentLoad; }
    public void setCurrentLoad(Integer currentLoad) { this.currentLoad = currentLoad; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
