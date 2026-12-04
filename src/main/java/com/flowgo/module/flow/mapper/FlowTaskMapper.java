package com.flowgo.module.flow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.flow.entity.FlowTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** 审批任务 Mapper。 */
@Mapper
public interface FlowTaskMapper extends BaseMapper<FlowTask> {

    /**
     * 审批动作的条件更新。
     *
     * <p>WHERE 里同时限定 status = 1 和 version：前者挡住二次审批，
     * 后者挡住「读到旧版本再写回」的丢失更新。两条同时成立才算一次有效审批。
     */
    @Update("UPDATE flow_task SET status = #{status}, comment = #{comment}, finished_at = NOW(), "
            + "version = version + 1 WHERE id = #{id} AND status = 1 AND version = #{version}")
    int decide(@Param("id") long id,
               @Param("status") int status,
               @Param("comment") String comment,
               @Param("version") long version);

    /** 同一实例同一节点还剩几个待办。会签判定用。 */
    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} "
            + "AND node_seq = #{nodeSeq} AND status = 1")
    int countTodo(@Param("instanceId") long instanceId, @Param("nodeSeq") int nodeSeq);

    /** 实例被驳回或撤销时，把剩下的待办一次性作废，避免它们挂在别人待办列表里。 */
    @Update("UPDATE flow_task SET status = #{status}, finished_at = NOW(), version = version + 1 "
            + "WHERE instance_id = #{instanceId} AND status = 1")
    int cancelRemaining(@Param("instanceId") long instanceId, @Param("status") int status);
}