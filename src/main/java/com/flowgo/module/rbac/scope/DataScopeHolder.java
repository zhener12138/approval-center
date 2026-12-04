package com.flowgo.module.rbac.scope;

/**
 * 把「本次调用受数据权限约束」这件事从切面传到 MyBatis 拦截器。
 *
 * <p>用 ThreadLocal 是因为两者之间隔着一整层框架，没有别的合法通道：
 * 拦截器拿不到 Service 方法签名，切面也拿不到 SQL。
 *
 * <p>必须在 finally 里清，否则线程池复用时权限会串到下一条请求上——
 * 那不是「多看了几行」，是把别人的数据给了另一个租户。
 */
public final class DataScopeHolder {

    private static final ThreadLocal<DataScopeContext> CURRENT = new ThreadLocal<>();

    private DataScopeHolder() {
    }

    public static void set(DataScopeContext context) {
        CURRENT.set(context);
    }

    /** 没有标记时返回 null，表示这次查询不受数据权限约束。 */
    public static DataScopeContext current() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}