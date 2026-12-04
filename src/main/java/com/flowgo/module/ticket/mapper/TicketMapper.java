package com.flowgo.module.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.ticket.entity.Ticket;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 工单 Mapper。
 *
 * <p>抢单/释放/状态流转这三个写操作**刻意不写成 MyBatis-Plus 的 updateById**，
 * 而是手写带条件的 UPDATE。原因：
 * <ul>
 *   <li>updateById 的 WHERE 只有主键，两个坐席同时抢会双双成功（后写覆盖先写），
 *       这是超抢的直接来源。</li>
 *   <li>"条件是否成立"必须由数据库的**行锁 + 当前读**来判定，不能先 SELECT 再 UPDATE。
 *       先查后改之间存在时间窗，窗有多大取决于 JVM 什么时候被调度，无法论证安全。</li>
 *   <li>返回值是受影响行数，0 表示"竞争失败"，这是一个**原子的信号**，
 *       不需要再查一次确认。800 并发下少一次查询就是少 800 次往返。</li>
 * </ul>
 */
@Mapper
public interface TicketMapper extends BaseMapper<Ticket> {

    /**
     * 抢单的数据库侧闸门（第二道）。
     *
     * <p>{@code owner_id IS NULL} 是核心条件：它同时承担"未被占用"与"并发互斥"两个职责。
     * InnoDB 在 RR 隔离级别下对这个 UPDATE 加的是行锁（id 命中主键），
     * 后到的更新会阻塞到前一个提交，然后看到 owner_id 已非 NULL，影响行数为 0。
     *
     * @return 1 = 抢到；0 = 已被他人抢走或状态不符
     */
    @Update("""
            UPDATE ticket
               SET owner_id = #{agentId},
                   status = 3,
                   grab_expire_at = #{grabExpireAt},
                   version = version + 1,
                   updated_at = NOW()
             WHERE id = #{ticketId}
               AND owner_id IS NULL
               AND status = 2
            """)
    int grabCas(@Param("ticketId") long ticketId,
                @Param("agentId") long agentId,
                @Param("grabExpireAt") LocalDateTime grabExpireAt);

    /**
     * 释放占位（超时 / 主动退回）。
     *
     * <p>{@code owner_id = #{agentId}} 这个条件不能省：A 超时释放的消息可能延迟到达，
     * 那时这张单已经被 B 抢走。没有这个条件，A 的释放会把 B 的占有清掉——
     * 也就是"释放了别人的单"，比超抢更难查。
     */
    @Update("""
            UPDATE ticket
               SET owner_id = NULL,
                   status = 2,
                   grab_expire_at = NULL,
                   version = version + 1,
                   updated_at = NOW()
             WHERE id = #{ticketId}
               AND owner_id = #{agentId}
               AND status = 3
            """)
    int releaseCas(@Param("ticketId") long ticketId, @Param("agentId") long agentId);

    /**
     * 实验 1b 专用：去掉 {@code owner_id IS NULL} 的裸抢语句。
     *
     * <p><b>它只被故障注入开关调用，生产路径永远走 {@link #grabCas}。</b>
     * 保留在 Mapper 里而不是反射改 SQL，是因为实验要跑在**同一份构建**上——
     * 同一个 jar，只差一个配置项，结论才有因果性。
     *
     * <p>注意连 {@code status = 2} 也一起去掉了。第一次做这个实验时只删了
     * {@code owner_id IS NULL}，超抢一条都没复现——因为 {@code status = 2}
     * 在行锁下同样能串行化：第一个人把状态改成 3 之后，后面的人条件不成立。
     * 这说明闸其实是**三重**的：Lua 闸、owner_id 判空、status 状态判断，
     * 任意一道还在，超抢就出不来。这条是被实验推翻的假设，记在这里别重踩。
     *
     * <p>现在只剩主键条件，N 个坐席会同时改成自己，每个都收到「成功」，
     * 最后落库的是最后一次写入。这才是超抢的真实形态：不是数据脏，
     * 是**多个坐席都以为自己抢到了**，然后各自去干活、各自给客户回话。
     */
    @Update("""
            UPDATE ticket
               SET owner_id = #{agentId},
                   status = 3,
                   grab_expire_at = #{grabExpireAt},
                   version = version + 1,
                   updated_at = NOW()
             WHERE id = #{ticketId}
            """)
    int grabCasUnguarded(@Param("ticketId") long ticketId,
                         @Param("agentId") long agentId,
                         @Param("grabExpireAt") LocalDateTime grabExpireAt);

    /** 抢占但未开工的单（供 MQ 消费端二次确认，防止消息延迟导致的误释放）。 */
    @Select("""
            SELECT * FROM ticket
             WHERE id = #{ticketId}
               AND owner_id = #{agentId}
               AND status = 3
               AND grab_expire_at <= #{now}
            """)
    Ticket selectExpiredGrab(@Param("ticketId") long ticketId,
                             @Param("agentId") long agentId,
                             @Param("now") LocalDateTime now);

    /** 工单池列表：只查状态=2（待抢）且未被占用的单。 */
    @Select("""
            SELECT * FROM ticket
             WHERE tenant_id = #{tenantId}
               AND pool_id = #{poolId}
               AND status = 2
               AND owner_id IS NULL
             ORDER BY priority ASC, created_at ASC
             LIMIT #{limit}
            """)
    List<Ticket> selectGrabbable(@Param("tenantId") long tenantId,
                                 @Param("poolId") long poolId,
                                 @Param("limit") int limit);

    /** SLA 超时扫描：按分片取一批，避免所有实例扫同一批数据。 */
    @Select("""
            SELECT * FROM ticket
             WHERE status IN (2, 3)
               AND sla_due_at IS NOT NULL
               AND sla_due_at <= #{now}
               AND MOD(id, #{shardTotal}) = #{shardIndex}
             LIMIT #{limit}
            """)
    List<Ticket> selectSlaBreached(@Param("now") LocalDateTime now,
                                   @Param("shardTotal") int shardTotal,
                                   @Param("shardIndex") int shardIndex,
                                   @Param("limit") int limit);

    /**
     * 状态流转（乐观锁）：把 version 作为条件的一部分。
     *
     * <p>为什么状态流转也要 CAS：坐席 A 提交审核的同时，组长可能把它驳回，
     * 两个操作都基于"处理中"这个读到的旧状态。用 version 做条件后，
     * 后执行的那个会失败，前端收到"工单状态已变化，请刷新"，
     * 而不是把已驳回的单改成待审核。
     */
    @Update("""
            UPDATE ticket
               SET status = #{toStatus},
                   version = version + 1,
                   updated_at = NOW()
             WHERE id = #{ticketId}
               AND status = #{fromStatus}
               AND version = #{version}
            """)
    int transit(@Param("ticketId") long ticketId,
                @Param("fromStatus") int fromStatus,
                @Param("toStatus") int toStatus,
                @Param("version") long version);

    /**
     * 一次性取全部「处理中」单按坐席分组的计数，用于坐席负载对账。
     *
     * <p>为什么不逐个坐席查：800 个坐席就是 800 次往返，
     * 每次都是独立查询，对账任务自己会变成负载来源。一条 GROUP BY 走
     * {@code idx_ticket_owner(owner_id, status)} 一次拿完。
     *
     * <p>{@code status = 3} 是刻意的：只有「处理中」占并发名额。
     * 待审核（4）的活已经交出去了，不该继续占着别人的机会。
     */
    @Select("""
            SELECT owner_id, COUNT(*) AS cnt
              FROM ticket
             WHERE status = 3 AND owner_id IS NOT NULL
             GROUP BY owner_id
            """)
    List<java.util.Map<String, Object>> countProcessingGrouped();
}
