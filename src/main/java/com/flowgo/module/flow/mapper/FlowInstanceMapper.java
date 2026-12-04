package com.flowgo.module.flow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.flow.entity.FlowInstance;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 流程实例 Mapper。 */
@Mapper
public interface FlowInstanceMapper extends BaseMapper<FlowInstance> {

    /**
     * 推进节点序号。
     *
     * <p>带 expectedSeq 条件是为了挡住「两个审批人同时通过最后一个待办」这种并发：
     * 两条 UPDATE 只有一条的 WHERE 成立，另一条 affected=0，调用方据此知道
     * 自己不该再重复创建下一节点任务。
     */
    @Update("UPDATE flow_instance SET current_seq = #{seq}, version = version + 1, updated_at = NOW() "
            + "WHERE id = #{id} AND status = 1 AND current_seq = #{expectedSeq}")
    int advanceSeq(@Param("id") long id, @Param("expectedSeq") int expectedSeq, @Param("seq") int seq);

    /** 结单。只有还在进行中的实例能被结掉，重复结单 affected=0。 */
    @Update("UPDATE flow_instance SET status = #{status}, version = version + 1, updated_at = NOW() "
            + "WHERE id = #{id} AND status = 1")
    int finish(@Param("id") long id, @Param("status") int status);
}