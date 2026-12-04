package com.flowgo.module.rbac.scope;

import com.flowgo.security.CurrentUser;
import com.flowgo.security.UserPrincipal;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/**
 * 给 {@link DataScope} 标注的方法装上数据权限上下文。
 *
 * <p>顺序是刻意的：先解析、再 {code proceed}、最后 finally 清。
 * 解析失败（比如账号没有角色、部门路径坏了）就在这里抛出去，
 * 业务方法根本不会执行——fail-closed，而不是「拿不到范围就给它看全部」。
 */
@Aspect
@Component
public class DataScopeAspect {

    private final DataScopeProvider provider;

    public DataScopeAspect(DataScopeProvider provider) {
        this.provider = provider;
    }

    @Around("@annotation(com.flowgo.module.rbac.scope.DataScope)")
    public Object applyScope(ProceedingJoinPoint joinPoint) throws Throwable {
        UserPrincipal principal = CurrentUser.get();
        DataScopeContext ctx = provider.resolve(principal.userId(), principal.deptId());
        DataScopeHolder.set(ctx);
        try {
            return joinPoint.proceed();
        } finally {
            DataScopeHolder.clear();
        }
    }
}