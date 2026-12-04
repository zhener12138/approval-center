package com.flowgo.module.flow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.flow.entity.FlowDef;
import com.flowgo.module.flow.entity.FlowInstance;
import com.flowgo.module.flow.entity.FlowNode;
import com.flowgo.module.flow.entity.FlowTask;
import com.flowgo.module.flow.entity.FlowTaskRecord;
import com.flowgo.module.flow.mapper.FlowDefMapper;
import com.flowgo.module.flow.mapper.FlowInstanceMapper;
import com.flowgo.module.flow.mapper.FlowNodeMapper;
import com.flowgo.module.flow.mapper.FlowTaskMapper;
import com.flowgo.module.flow.mapper.FlowTaskRecordMapper;
import com.flowgo.module.notify.service.NotifyService;
import com.flowgo.module.rbac.entity.SysDept;
import com.flowgo.module.rbac.mapper.SysDeptMapper;
import com.flowgo.module.rbac.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 审批流服务。
 *
 * <p>整条链路只有一个场景：退款/补偿类工单需要组长批一下。所以这里没有
 * 图形化建模、没有并行网关、没有会签算法——两个节点的顺序表足够。
 * 上一套 BPMN 引擎的代价是：配置要靠人维护、出问题要读引擎源码、
 * 而收益在「只有一条链」的前提下等于零。
 *
 * <p>并发控制的两道闸：
 * flow_task.decide 带 status=1 AND version=N 条件更新——同一个人点两次只成一次；
 * flow_instance.advanceSeq 带 current_seq 条件更新——两个人同时批最后一个节点，
 * 只有一个能把实例推进到下一序号，另一个会拿到 affected=0 从而不重复生成下一节点待办。
 */
@Service
public class FlowService {

    private static final Logger log = LoggerFactory.getLogger(FlowService.class);

    /** 退款审批的流程定义编码，种子数据里只有这一条。 */
    public static final String DEF_TICKET_REFUND = "TICKET_REFUND";

    private final FlowDefMapper flowDefMapper;
    private final FlowNodeMapper flowNodeMapper;
    private final FlowInstanceMapper flowInstanceMapper;
    private final FlowTaskMapper flowTaskMapper;
    private final FlowTaskRecordMapper flowTaskRecordMapper;
    private final SysUserMapper sysUserMapper;
    private final SysDeptMapper sysDeptMapper;
    private final NotifyService notifyService;
    private final List<FlowBizHandler> handlers;

    public FlowService(FlowDefMapper flowDefMapper,
                       FlowNodeMapper flowNodeMapper,
                       FlowInstanceMapper flowInstanceMapper,
                       FlowTaskMapper flowTaskMapper,
                       FlowTaskRecordMapper flowTaskRecordMapper,
                       SysUserMapper sysUserMapper,
                       SysDeptMapper sysDeptMapper,
                       NotifyService notifyService,
                       List<FlowBizHandler> handlers) {
        this.flowDefMapper = flowDefMapper;
        this.flowNodeMapper = flowNodeMapper;
        this.flowInstanceMapper = flowInstanceMapper;
        this.flowTaskMapper = flowTaskMapper;
        this.flowTaskRecordMapper = flowTaskRecordMapper;
        this.sysUserMapper = sysUserMapper;
        this.sysDeptMapper = sysDeptMapper;
        this.notifyService = notifyService;
        this.handlers = handlers;
    }

    /**
     * 发起审批。
     *
     * <p>bizNo 撞唯一索引会抛 DuplicateKeyException，由全局异常处理器翻成
     * CONFLICT（幂等命中）。这意味着重复提交不会产生第二条审批链，
     * 也不会静默成功——调用方能明确知道「已经发起过了」。
     */
    @Transactional(rollbackFor = Exception.class)
    public FlowInstance start(String defCode, String bizNo, String title, String formJson,
                              long starterId, long starterDeptId) {
        FlowDef def = flowDefMapper.selectOne(Wrappers.<FlowDef>lambdaQuery()
                .eq(FlowDef::getCode, defCode)
                .eq(FlowDef::getStatus, 1)
                .orderByDesc(FlowDef::getVersion)
                .last("LIMIT 1"));
        if (def == null) {
            throw new BusinessException(ErrorCode.FLOW_DEF_INVALID, "流程定义不存在或已停用：" + defCode);
        }

        FlowInstance inst = new FlowInstance();
        inst.setFlowDefId(def.getId());
        inst.setBizNo(bizNo);
        inst.setTitle(title);
        inst.setFormJson(formJson);
        inst.setStatus(FlowInstance.STATUS_RUNNING);
        inst.setCurrentSeq(1);
        inst.setStarterId(starterId);
        inst.setStarterDeptId(starterDeptId);
        inst.setVersion(0L);
        flowInstanceMapper.insert(inst);

        createTasksForSeq(inst, def.getId(), 1);
        return inst;
    }

    /** 通过。最后一个节点通过后实例结单并回调业务方。 */
    @Transactional(rollbackFor = Exception.class)
    public void approve(long taskId, long operatorId, String comment) {
        FlowTask task = requireTodo(taskId, operatorId);
        FlowInstance inst = requireRunning(task.getInstanceId());

        if (flowTaskMapper.decide(taskId, FlowTask.STATUS_APPROVED, comment, task.getVersion()) == 0) {
            throw new BusinessException(ErrorCode.TASK_ALREADY_FINISHED, "该审批已处理，请刷新待办列表");
        }
        writeRecord(task, operatorId, FlowTaskRecord.ACTION_APPROVE, comment);

        // 会签：同节点只要还有人没批，实例就停在这里
        if (flowTaskMapper.countTodo(inst.getId(), task.getNodeSeq()) > 0) {
            return;
        }

        List<FlowNode> nodes = flowNodeMapper.selectByDef(inst.getFlowDefId());
        int nextSeq = task.getNodeSeq() + 1;
        boolean hasNext = nodes.stream().anyMatch(n -> n.getSeq() == nextSeq);

        if (!hasNext) {
            if (flowInstanceMapper.finish(inst.getId(), FlowInstance.STATUS_APPROVED) == 0) {
                // 并发下另一个人已经把实例结掉了，这里不重复回调
                return;
            }
            fireHandlers(inst.getBizNo(), true);
            return;
        }

        if (flowInstanceMapper.advanceSeq(inst.getId(), task.getNodeSeq(), nextSeq) == 0) {
            return;
        }
        createTasksForSeq(inst, inst.getFlowDefId(), nextSeq);
    }

    /** 驳回：实例直接结束，剩余待办一次性作废，否则它们会永远挂在别人待办里。 */
    @Transactional(rollbackFor = Exception.class)
    public void reject(long taskId, long operatorId, String comment) {
        FlowTask task = requireTodo(taskId, operatorId);
        FlowInstance inst = requireRunning(task.getInstanceId());

        if (flowTaskMapper.decide(taskId, FlowTask.STATUS_REJECTED, comment, task.getVersion()) == 0) {
            throw new BusinessException(ErrorCode.TASK_ALREADY_FINISHED, "该审批已处理，请刷新待办列表");
        }
        writeRecord(task, operatorId, FlowTaskRecord.ACTION_REJECT, comment);

        if (flowInstanceMapper.finish(inst.getId(), FlowInstance.STATUS_REJECTED) == 0) {
            return;
        }
        flowTaskMapper.cancelRemaining(inst.getId(), FlowTask.STATUS_TIMEOUT_CLOSED);
        fireHandlers(inst.getBizNo(), false);
    }

    /** 我的待办。只查进行中的，已办去流水里翻。 */
    public List<FlowTask> todoOf(long userId) {
        return flowTaskMapper.selectList(Wrappers.<FlowTask>lambdaQuery()
                .eq(FlowTask::getAssigneeId, userId)
                .eq(FlowTask::getStatus, FlowTask.STATUS_TODO)
                .orderByAsc(FlowTask::getCreatedAt));
    }

    public Optional<FlowInstance> findByBizNo(String bizNo) {
        return Optional.ofNullable(flowInstanceMapper.selectOne(
                Wrappers.<FlowInstance>lambdaQuery().eq(FlowInstance::getBizNo, bizNo)));
    }

    // ------------------------------------------------------------------

    private FlowTask requireTodo(long taskId, long operatorId) {
        FlowTask task = flowTaskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "审批任务不存在");
        }
        if (!task.getAssigneeId().equals(operatorId)) {
            throw new BusinessException(ErrorCode.TASK_NOT_ASSIGNEE, "这条待办不属于你");
        }
        if (task.getStatus() != FlowTask.STATUS_TODO) {
            throw new BusinessException(ErrorCode.TASK_ALREADY_FINISHED, "该审批已处理");
        }
        return task;
    }

    private FlowInstance requireRunning(long instanceId) {
        FlowInstance inst = flowInstanceMapper.selectById(instanceId);
        if (inst == null || inst.getStatus() != FlowInstance.STATUS_RUNNING) {
            throw new BusinessException(ErrorCode.INSTANCE_NOT_ACTIVE, "该审批流程已结束");
        }
        return inst;
    }

    private void createTasksForSeq(FlowInstance inst, long flowDefId, int seq) {
        FlowNode node = flowNodeMapper.selectOne(Wrappers.<FlowNode>lambdaQuery()
                .eq(FlowNode::getFlowDefId, flowDefId)
                .eq(FlowNode::getSeq, seq));
        if (node == null) {
            return;
        }
        List<Long> approvers = resolveApprovers(node, inst.getStarterId(), inst.getStarterDeptId());
        if (approvers.isEmpty()) {
            throw new BusinessException(ErrorCode.NODE_NO_APPROVER,
                    "节点「" + node.getName() + "」找不到审批人，流程无法发起");
        }
        for (Long assignee : approvers) {
            FlowTask t = new FlowTask();
            t.setInstanceId(inst.getId());
            t.setNodeId(node.getId());
            t.setNodeSeq(seq);
            t.setAssigneeId(assignee);
            t.setStatus(FlowTask.STATUS_TODO);
            t.setVersion(0L);
            flowTaskMapper.insert(t);
            notifyTodo(assignee, node.getName(), inst.getTitle());
        }
        log.info("flow instance={} seq={} 生成 {} 条待办", inst.getId(), seq, approvers.size());
    }

    /**
     * 把节点上的「谁审」翻译成具体用户。
     *
     * <p>「发起人主管」是按部门往上找的：先看本部门有没有组长，没有就顺着
     * parent_id 往上爬。爬到根还没人，就抛 NODE_NO_APPROVER —— 宁可发起失败，
     * 也不要创建一批没人认领的待办，那种单子会永久卡在系统里。
     */
    private List<Long> resolveApprovers(FlowNode node, long starterId, long starterDeptId) {
        return switch (node.getApproverType()) {
            case FlowNode.APPROVER_USER -> List.of(Long.parseLong(node.getApproverRef()));
            case FlowNode.APPROVER_ROLE -> sysUserMapper.selectUserIdsByRoleCode(node.getApproverRef());
            case FlowNode.APPROVER_STARTER_LEADER -> leaderOfDeptChain(starterDeptId);
            case FlowNode.APPROVER_DEPT_HEAD -> leaderOfDeptChain(starterDeptId);
            default -> new ArrayList<>();
        };
    }

    private List<Long> leaderOfDeptChain(long deptId) {
        long cursor = deptId;
        // 部门树最多爬 10 层，防止脏数据 parent_id 成环把线程卡死
        for (int depth = 0; depth < 10 && cursor > 0; depth++) {
            List<Long> leaders = sysUserMapper.selectUserIdsByDeptAndRole(cursor, "LEADER");
            if (!leaders.isEmpty()) {
                return leaders;
            }
            SysDept dept = sysDeptMapper.selectOneById(cursor);
            if (dept == null) {
                break;
            }
            cursor = dept.getParentId() == null ? 0L : dept.getParentId();
        }
        return List.of();
    }

    /**
     * 给新待办的审批人发站内信。
     *
     * <p>和工单通知不同，这里失败不记 warn 就完事——待办已经在库里了，
     * 审批人刷新待办列表照样能看到。通知只是把「需要你处理」这件事推到他眼前，
     * 它丢了的后果是慢半天，不是丢数据。
     */
    private void notifyTodo(long assigneeId, String nodeName, String title) {
        try {
            notifyService.send(assigneeId, "你有新的审批待办",
                    "节点「" + nodeName + "」待你审批：" + title);
        } catch (RuntimeException ex) {
            log.warn("待办通知失败 assignee={} node={}", assigneeId, nodeName, ex);
        }
    }

    private void writeRecord(FlowTask task, long operatorId, int action, String comment) {
        FlowTaskRecord rec = new FlowTaskRecord();
        rec.setTaskId(task.getId());
        rec.setInstanceId(task.getInstanceId());
        rec.setOperatorId(operatorId);
        rec.setAction(action);
        rec.setComment(comment);
        flowTaskRecordMapper.insert(rec);
    }

    private void fireHandlers(String bizNo, boolean approved) {
        String bizType = bizNo.contains("-") ? bizNo.substring(0, bizNo.indexOf('-')) : bizNo;
        for (FlowBizHandler h : handlers) {
            if (!h.bizType().equalsIgnoreCase(bizType)) {
                continue;
            }
            if (approved) {
                h.onApproved(bizNo);
            } else {
                h.onRejected(bizNo);
            }
        }
    }
}