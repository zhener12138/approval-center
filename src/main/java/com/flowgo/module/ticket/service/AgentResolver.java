package com.flowgo.module.ticket.service;

import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.ticket.entity.Agent;
import com.flowgo.module.ticket.mapper.AgentMapper;
import com.flowgo.security.CurrentUser;
import org.springframework.stereotype.Service;

/**
 * 把「登录用户」翻译成「坐席」。
 *
 * <p>这两个概念不是一回事：管理员、客户、组长都是系统用户，但只有坐席能抢单。
 * 如果把 userId 直接当 agentId 用，某天管理员点了抢单按钮就会写到别人的数据上，
 * 而且不会报错——这是最难排查的一类 bug。所以这里强制做一次显式映射，
 * 映射不到就抛业务异常，而不是返回 null 让上层猜。
 */
@Service
public class AgentResolver {

    private final AgentMapper agentMapper;

    public AgentResolver(AgentMapper agentMapper) {
        this.agentMapper = agentMapper;
    }

    /** 当前登录用户对应的坐席；没有则抛 403。 */
    public Agent requireCurrentAgent() {
        Long userId = CurrentUser.id();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未登录");
        }
        Agent agent = agentMapper.selectByUserId(userId);
        if (agent == null) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "当前账号不是坐席，无法执行该操作");
        }
        return agent;
    }

    /** 当前用户对应的坐席，没有则返回 null（用于列表查询这类可降级场景）。 */
    public Long currentAgentIdOrNull() {
        Long userId = CurrentUser.id();
        if (userId == null) {
            return null;
        }
        Agent agent = agentMapper.selectByUserId(userId);
        return agent == null ? null : agent.getId();
    }
}