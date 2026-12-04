package com.flowgo;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 企业审批与工单中心。
 *
 * <p>定位：这不是"又一个 CRUD 管理系统"，三块真东西都在本仓库里自己实现——
 * 流程引擎（顺序审批 + 会签/或签 + 驳回定点回退）、RBAC 数据权限（部门树子树过滤）、
 * 本地消息表（事务内落库、事务外投递，含指数退避与死信）。
 *
 * <p>刻意不引入 Flowable / Camunda：那套引擎 40 万行，为了 4 种节点类型引入它，
 * 面试里问"你们的流程引擎怎么处理会签加签和驳回回退"时，答案会变成"框架做的"。
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.flowgo.module.**.mapper")
public class ApprovalCenterApplication {
    public static void main(String[] args) {
        SpringApplication.run(ApprovalCenterApplication.class, args);
    }
}
