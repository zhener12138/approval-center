package com.flowgo.module.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.rbac.entity.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 用户 Mapper。 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("SELECT * FROM sys_user WHERE username = #{username}")
    SysUser selectByUsername(@Param("username") String username);

    /**
     * 一次查出用户的全部权限点编码。
     *
     * <p>做成一条 JOIN 而不是「先查角色再查权限」两次往返：登录只是低频操作，
     * 但把 N+1 写进代码会成为习惯，遇到高频场景时同样的写法就是事故。
     */
    @Select("""
            SELECT DISTINCT p.code
              FROM sys_user_role ur
              JOIN sys_role_permission rp ON rp.role_id = ur.role_id
              JOIN sys_permission p ON p.id = rp.permission_id
             WHERE ur.user_id = #{userId}
            """)
    List<String> selectPermissionCodes(@Param("userId") long userId);

    /** 用户所属角色（含 data_scope），数据权限拦截器要用。 */
    @Select("""
            SELECT r.* FROM sys_role r
              JOIN sys_user_role ur ON ur.role_id = r.id
             WHERE ur.user_id = #{userId}
            """)
    List<com.flowgo.module.rbac.entity.SysRole> selectRoles(@Param("userId") long userId);

    /**
     * 只取 data_scope 取值（1 仅本人 / 2 本部门 / 3 本部门及下级 / 4 全部）。
     *
     * <p>和 {@link #selectRoles(long)} 的区别：那个返回整行，用于需要角色名的场景；
     * 数据权限只关心这四档，查询列少一列、对象少一层转换。DISTINCT 是必需的——
     * 一个人挂两个角色、两个角色都是 2 的时候，不去重会多查出一份部门维度，
     * 虽然结果一样但白跑一次子树展开。
     */
    @Select("SELECT DISTINCT r.data_scope FROM sys_role r "
            + "JOIN sys_user_role ur ON ur.role_id = r.id WHERE ur.user_id = #{userId}")
    List<Integer> selectDataScopes(@Param("userId") long userId);

    /** 按角色码取启用用户。审批节点是「角色」时用它把角色摊成人。 */
    @Select("SELECT u.id FROM sys_user u "
            + "JOIN sys_user_role ur ON ur.user_id = u.id "
            + "JOIN sys_role r ON r.id = ur.role_id "
            + "WHERE r.code = #{roleCode} AND u.status = 1")
    List<Long> selectUserIdsByRoleCode(@Param("roleCode") String roleCode);

    /** 指定部门内某个角色的启用用户，用于「发起人主管」这类相对审批人。 */
    @Select("SELECT u.id FROM sys_user u "
            + "JOIN sys_user_role ur ON ur.user_id = u.id "
            + "JOIN sys_role r ON r.id = ur.role_id "
            + "WHERE u.dept_id = #{deptId} AND r.code = #{roleCode} AND u.status = 1")
    List<Long> selectUserIdsByDeptAndRole(@Param("deptId") long deptId,
                                          @Param("roleCode") String roleCode);
}