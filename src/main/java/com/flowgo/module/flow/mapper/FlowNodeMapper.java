package com.flowgo.module.flow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.flow.entity.FlowNode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 流程节点 Mapper。 */
@Mapper
public interface FlowNodeMapper extends BaseMapper<FlowNode> {

    @Select("SELECT * FROM flow_node WHERE flow_def_id = #{flowDefId} ORDER BY seq ASC")
    List<FlowNode> selectByDef(@Param("flowDefId") long flowDefId);
}