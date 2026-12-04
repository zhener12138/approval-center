package com.flowgo.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.flowgo.module.rbac.scope.DataScopeHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 拦截器链。
 *
 * <p>顺序是有讲究的：乐观锁必须排在分页之前。分页插件会在 SQL 末尾追加 LIMIT，
 * 如果乐观锁排在后面，它拿到的 BoundSql 已经被改写过，@Version 的 SET 子句
 * 可能落不到正确位置。这类顺序错误不会报错，只会在并发场景偶发丢更新——
 * 属于最难查的一类 bug，所以在这里固定住。
 */
@Configuration
public class MybatisPlusConfig {

    private final DataScopeHandler dataScopeHandler;

    public MybatisPlusConfig(DataScopeHandler dataScopeHandler) {
        this.dataScopeHandler = dataScopeHandler;
    }

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        // 1. 乐观锁：@Version 字段在 UPDATE 时自动带上 version = ? 与 version + 1
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());

        // 2. 数据权限：把 @DataScope 方法里的可见范围拼进 where
        //    必须排在分页之前。分页插件会基于「当前 SQL 文本」再生成 count 语句，
        //    如果分页先跑，count 用的就是没过滤的 SQL——列表只返回 3 条，
        //    total 却报 5000，前端翻页翻出一堆空页。这个错误不报错、不抛异常，
        //    只在翻到第二页时才看得出来。
        interceptor.addInnerInterceptor(new DataPermissionInterceptor(dataScopeHandler));

        // 3. 分页：maxLimit 兜底，防止前端传 size=100000 把内存打爆
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setMaxLimit(500L);
        pagination.setOverflow(false);
        interceptor.addInnerInterceptor(pagination);

        return interceptor;
    }
}
