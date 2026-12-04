package com.flowgo.module.rbac.scope;

import com.flowgo.module.rbac.entity.SysRole;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 一次数据权限解析的结果。
 *
 * <p>字段是「判定结果」不是「原始配置」：{@code sys_role.data_scope} 存的是 1/2/3/4，
 * 但拦截器真正要回答的只有两个问题——要不要限制、限制到哪些部门。
 * 把这两个问题在中途定死，改写 SQL 的代码就不必再关心角色、并集、优先级这些业务规则。
 *
 * <p><b>多角色取并集</b>：同一个人既是「售后坐席（仅本人）」又是「账务组组长（本部门）」时，
 * 他应该能看到两边的数据。取交集在安全上更保守，但会让兼职岗位的人完全没法干活——
 * 这类系统里「看不见该看的」比「多看一眼」更容易出事。任一角色是「全部」时直接放开，
 * 这是并集的自然结果。
 *
 * @param userId   当前用户
 * @param deptId   当前用户所在部门
 * @param all      是否有角色给了「全部数据」
 * @param self     是否有角色给了「仅本人」
 * @param needDept 是否需要展开部门子树（出现了 2 或 3）
 * @param deptIds  展开后的可见部门 id 集合（已含本部门）
 */
public record DataScopeContext(long userId, long deptId,
                               boolean all, boolean self, boolean needDept,
                               List<Long> deptIds) {

    /**
     * 把一组 data_scope 取值折叠成判定结果。纯函数，不碰数据库。
     *
     * <p>未知取值按「仅本人」处理：将来加了第五种 scope 却忘了改这里，
     * 结果是权限收紧而不是放开。权限相关的默认值只能往安全方向错。
     */
    public static DataScopeContext resolve(long userId, long deptId, Collection<Integer> scopes) {
        boolean all = false;
        boolean self = false;
        boolean needDept = false;
        if (scopes != null) {
            for (Integer s : scopes) {
                if (s == null) {
                    continue;
                }
                switch (s) {
                    case SysRole.SCOPE_ALL -> all = true;
                    case SysRole.SCOPE_SELF -> self = true;
                    case SysRole.SCOPE_DEPT, SysRole.SCOPE_DEPT_AND_CHILD -> needDept = true;
                    default -> self = true;
                }
            }
        }
        if (!all && !self && !needDept) {
            // 一个角色都没配，不等于「看全部」
            self = true;
        }
        return new DataScopeContext(userId, deptId, all, self, needDept, new ArrayList<>());
    }

    public DataScopeContext withDeptIds(List<Long> ids) {
        return new DataScopeContext(userId, deptId, all, self, needDept,
                ids == null ? new ArrayList<>() : new ArrayList<>(ids));
    }

    /** 既没有部门维度也没有本人维度，说明范围没解析出来，拦截器必须按失败处理而不是放行。 */
    public boolean unresolvable() {
        return !all && !self && (deptIds == null || deptIds.isEmpty());
    }
}