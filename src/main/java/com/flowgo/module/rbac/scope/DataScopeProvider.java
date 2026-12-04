package com.flowgo.module.rbac.scope;

import com.flowgo.module.rbac.entity.SysDept;
import com.flowgo.module.rbac.mapper.SysDeptMapper;
import com.flowgo.module.rbac.mapper.SysUserMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 组装 {@link DataScopeContext}：查角色拿 data_scope，再按需展开部门子树。
 *
 * <p><b>为什么不缓存</b>：一次列表请求只解析一次，开销是两条走主键/唯一索引的查询。
 * 缓存的代价是「改了角色权限要等 TTL 才生效」——权限系统的失效延迟比几十微秒贵得多。
 * 真要优化，先解决失效广播，而不是先加缓存。
 */
@Component
public class DataScopeProvider {

    private final SysUserMapper sysUserMapper;
    private final SysDeptMapper sysDeptMapper;

    public DataScopeProvider(SysUserMapper sysUserMapper, SysDeptMapper sysDeptMapper) {
        this.sysUserMapper = sysUserMapper;
        this.sysDeptMapper = sysDeptMapper;
    }

    public DataScopeContext resolve(long userId, long deptId) {
        List<Integer> scopes = sysUserMapper.selectDataScopes(userId);
        DataScopeContext ctx = DataScopeContext.resolve(userId, deptId, scopes);
        if (ctx.all() || !ctx.needDept() || deptId <= 0) {
            return ctx;
        }
        SysDept own = sysDeptMapper.selectOneById(deptId);
        if (own == null || own.getPath() == null || own.getPath().isBlank()) {
            // 部门查不到时退化成「没有部门维度」而不是「只有本部门 id」——
            // 后者会让一个 id 恰好等于 deptId 的空壳部门把权限放大。
            return ctx.withDeptIds(List.of());
        }
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(deptId);
        List<SysDept> subtree = sysDeptMapper.selectSubtree(own.getPath());
        for (SysDept d : subtree) {
            if (d.getId() != null) {
                ids.add(d.getId());
            }
        }
        return ctx.withDeptIds(new ArrayList<>(ids));
    }
}