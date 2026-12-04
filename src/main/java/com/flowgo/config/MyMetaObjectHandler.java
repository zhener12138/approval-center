package com.flowgo.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * createdAt / updatedAt 自动填充。
 *
 * <p>为什么不在数据库用 DEFAULT CURRENT_TIMESTAMP 了事：抢单链路上要拿
 * created_at 做「15 分钟是否到期」的判断，如果时间由数据库生成，应用侧
 * 就必须回查一次才能拿到值——在 800 并发下这是 800 次多余往返。
 * 由应用填充后，插入完内存里就有值。
 *
 * <p>代价是应用与数据库时钟必须同步（容器里都挂同一个时区），
 * 这一点写进部署说明。
 */
@Component
public class MyMetaObjectHandler implements MetaObjectHandler {

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        strictInsertFill(metaObject, "createdAt", LocalDateTime.class, now);
        strictInsertFill(metaObject, "updatedAt", LocalDateTime.class, now);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        strictUpdateFill(metaObject, "updatedAt", LocalDateTime.class, LocalDateTime.now());
    }
}
