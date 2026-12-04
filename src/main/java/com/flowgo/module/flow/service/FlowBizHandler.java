package com.flowgo.module.flow.service;

/**
 * 审批结果回调。
 *
 * <p>flow 模块不认识工单，只认 bizNo 前缀：业务方自己注册一个实现，
 * 审批结束后被回调。这样做的好处是 flow 可以被别的业务复用，
 * 坏处是回调在同一个事务里跑——所以实现方不许在这里发 HTTP、发 MQ，
 * 只能改自己库里的状态。真要做异步副作用的，走 outbox_message。
 */
public interface FlowBizHandler {

    /** 匹配的 bizNo 前缀，如 "TICKET"。 */
    String bizType();

    void onApproved(String bizNo);

    void onRejected(String bizNo);
}