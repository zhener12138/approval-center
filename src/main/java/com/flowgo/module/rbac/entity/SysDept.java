package com.flowgo.module.rbac.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 部门（树）。
 *
 * <p>{@code path} 存祖先路径，形如 /1/5/9/。这是「空间换时间」的经典用法：
 * 查某部门整棵子树只需要
 * <pre>WHERE path LIKE '/1/5/%'</pre>
 * 一次索引前缀扫描，而不需要递归 CTE 或应用层递归查询。
 *
 * <p>代价是移动部门时要重写整棵子树的 path。移动部门是低频操作（一年几次），
 * 而查子树是高频操作（每次带数据权限的列表查询都要用），这笔账明显划算。
 *
 * <p>注意 LIKE 的前缀必须以斜杠结尾，否则 /1/5 会错误匹配 /1/50 和 /1/51——
 * 这类 bug 在测试数据里看不出来，线上部门编号一多就炸。所以 path 永远带首尾斜杠，
 * 且拼接时强制规范。
 */
@TableName("sys_dept")
public class SysDept {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long parentId;

    /** 祖先路径，含自身，形如 /1/5/9/。 */
    private String path;

    private String name;

    private Integer sort;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getSort() { return sort; }
    public void setSort(Integer sort) { this.sort = sort; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}