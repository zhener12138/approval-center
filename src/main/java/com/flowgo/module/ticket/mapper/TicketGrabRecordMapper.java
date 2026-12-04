package com.flowgo.module.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.ticket.entity.TicketGrabRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 抢单尝试记录 Mapper。统计口径全部从这里出，不另建汇总表。 */
@Mapper
public interface TicketGrabRecordMapper extends BaseMapper<TicketGrabRecord> {

    /**
     * 超抢检测：同一张单出现多条"成功"记录。
     *
     * <p>这是炸点实验 1（关掉 Lua 闸）的核心观测点。正常实现下这个查询
     * 永远返回空——一旦有行，就说明有两道闸中至少一道失效了。
     */
    @Select("""
            SELECT ticket_id, COUNT(*) AS success_count
              FROM ticket_grab_record
             WHERE result = 1
             GROUP BY ticket_id
            HAVING COUNT(*) > 1
             LIMIT #{limit}
            """)
    List<Map<String, Object>> findOversold(@Param("limit") int limit);

    /**
     * 批量写入。单条 INSERT 在 800 并发下撑不住——实测 30 秒内 77922 次提交，
     * 单条插入只能落 34646 条（44%），剩下的全被线程池丢掉了。
     * 一条 SQL 插 500 行，往返次数直接降两个数量级。
     */
    @Insert("""
            <script>
            INSERT INTO ticket_grab_record (ticket_id, agent_id, result, cost_ms, trace_id, created_at) VALUES
            <foreach collection=\"list\" item=\"it\" separator=\",\">
                (#{it.ticketId}, #{it.agentId}, #{it.result}, #{it.costMs}, #{it.traceId}, NOW())
            </foreach>
            </script>
            """)
    int insertBatch(@Param("list") List<TicketGrabRecord> list);
}
