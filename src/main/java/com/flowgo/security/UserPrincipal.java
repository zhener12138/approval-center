package com.flowgo.security;

import java.util.List;

/**
 * 认证后的当前用户快照。
 *
 * <p>只带鉴权必需字段，不带密码、不带部门实体。原因是它会进 ThreadLocal，
 * 生命周期比一次数据库查询长得多，字段越少越不容易被误用或泄漏。
 */
public record UserPrincipal(long userId, long deptId, List<String> permissions) {

    public boolean hasPermission(String code) {
        return permissions != null && permissions.contains(code);
    }
}
