package com.flowgo.module.notify.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.flowgo.module.notify.entity.NotifyMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 站内信 Mapper。 */
@Mapper
public interface NotifyMessageMapper extends BaseMapper<NotifyMessage> {

    @Select("SELECT COUNT(*) FROM notify_message WHERE user_id = #{userId} AND status = 0")
    int countUnread(@Param("userId") long userId);

    /** 全部已读。带 user_id 条件，避免 A 把 B 的消息标成已读。 */
    @Update("UPDATE notify_message SET status = 1 WHERE user_id = #{userId} AND status = 0")
    int markAllRead(@Param("userId") long userId);
}