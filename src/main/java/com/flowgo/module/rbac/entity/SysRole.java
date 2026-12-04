package com.flowgo.module.rbac.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 角色，携带数据权限范围。
 *
 * <p>{@code dataScope} 是这个项目里「数据权限」的全部载体：
 * 1 仅本人、2 本部门、3 本部门及下级、4 全部。
 *
 * <p>把范围放在角色上而不是用户上，是因为同一个人可能有多个角色，
 * 取<b>并集</b>比取交集更符合直觉：兼任「售后坐席」和「账务组组长」的人，
 * 应该能看到两个范围的数据。这一点在 DataScopeInterceptor 里实现。
 */
@TableName("sys_role")
public class SysRole {

    public static final int SCOPE_SELF = 1;
    public static final int SCOPE_DEPT = 2;
    public static final int SCOPE_DEPT_AND_CHILD = 3;
    public static final int SCOPE_ALL = 4;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String code;

    private String name;

    private Integer dataScope;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getDataScope() { return dataScope; }
    public void setDataScope(Integer dataScope) { this.dataScope = dataScope; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}