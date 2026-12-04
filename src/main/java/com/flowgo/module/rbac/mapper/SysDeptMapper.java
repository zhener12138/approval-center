package com.flowgo.module.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.rbac.entity.SysDept;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 部门 Mapper。 */
@Mapper
public interface SysDeptMapper extends BaseMapper<SysDept> {

    @Select("SELECT * FROM sys_dept WHERE id = #{id}")
    SysDept selectOneById(@Param("id") long id);

    /**
     * 按 path 前缀取子树，供数据权限（data_scope = 2/3，本部门 / 本部门及下级）使用。
     *
     * <p>三个不能改的约定，改动前先看这里：
     * <ul>
     *   <li>用 path 前缀匹配，不用递归 CTE。部门树只有十几层，前缀匹配走索引即可，
     *       递归 CTE 在 MySQL 5.7 上干脆不支持。</li>
     *   <li>传入的前缀必须带尾部斜杠（{@code /1/5/} 而不是 {@code /1/5}），
     *       否则 {@code /1/5} 会错误命中 {@code /1/50}——把别的部门的人放进来。</li>
     *   <li>拼接用 CONCAT 不用 {@code ||}：H2 与 MySQL 的字符串拼接语法不同，
     *       用 CONCAT 两边都能跑，测试与生产执行的才是同一份 SQL。</li>
     * </ul>
     */
    @Select("SELECT * FROM sys_dept WHERE path LIKE CONCAT(#{path}, '%')")
    List<SysDept> selectSubtree(@Param("path") String path);
}