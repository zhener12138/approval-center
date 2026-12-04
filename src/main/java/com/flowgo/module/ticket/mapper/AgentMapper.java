package com.flowgo.module.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.ticket.entity.Agent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 坐席 Mapper。 */
@Mapper
public interface AgentMapper extends BaseMapper<Agent> {

    @Select("SELECT * FROM agent WHERE user_id = #{userId}")
    Agent selectByUserId(@Param("userId") long userId);

    /** 自动派单：池内在线、且负载最低的坐席。 */
    @Select("""
            SELECT * FROM agent
             WHERE pool_id = #{poolId}
               AND status = 1
               AND current_load < max_concurrent
             ORDER BY current_load ASC, id ASC
             LIMIT #{limit}
            """)
    List<Agent> selectLeastLoaded(@Param("poolId") long poolId, @Param("limit") int limit);

    /**
     * 增量维护 DB 侧负载冗余值。
     *
     * <p>为什么需要它：{@code current_load} 一直在 DB 里，而真正在涨的计数在 Redis。
     * 压测实测——Redis 里 800 个坐席全是 load=5，DB 里 {@code SUM(current_load)} 是 0。
     * 而自动派单的候选筛选（{@link #selectLeastLoaded}）读的就是 DB 这一列，
     * 于是「负载最低」永远返回同一批人，派单等于失效，还会把同一个坐席压穿。
     *
     * <p>用 {@code GREATEST(...,0)} 兜底：减到负数说明释放路径重复执行了，
     * 负数会让 {@code current_load < max_concurrent} 恒真，比 0 更危险。
     */
    @org.apache.ibatis.annotations.Update("""
            UPDATE agent
               SET current_load = GREATEST(current_load + #{delta}, 0),
                   updated_at = NOW()
             WHERE id = #{agentId}
            """)
    int bumpLoad(@Param("agentId") long agentId, @Param("delta") int delta);

    /** 条件更新负载，用于 Redis 计数与 DB 冗余值的收敛。 */
    @org.apache.ibatis.annotations.Update("""
            UPDATE agent SET current_load = #{load}, updated_at = NOW()
             WHERE id = #{agentId}
            """)
    int updateLoad(@Param("agentId") long agentId, @Param("load") int load);

    /**
     * 把手上一张处理中单都没有的坐席负载归零。
     *
     * <p>对账查询是 {@code GROUP BY owner_id}，
     * 一张单都没有的人根本不出现在结果集里，靠对账循环永远修不到他们。
     * 而这些人恰恰最危险——负载卡在 5，永远被 {@code current_load < max_concurrent}
     * 挡在候选名单外，明明闲着却抢不到单。
     */
    @org.apache.ibatis.annotations.Update("""
            UPDATE agent
               SET current_load = 0, updated_at = NOW()
             WHERE current_load > 0
               AND NOT EXISTS (SELECT 1 FROM ticket t
                                WHERE t.owner_id = agent.id AND t.status = 3)
            """)
    int resetIdleLoad();
}
