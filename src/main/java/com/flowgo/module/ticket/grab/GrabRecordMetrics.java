package com.flowgo.module.ticket.grab;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.LongAdder;

/**
 * 抢单记录（观测数据）的收发计数。
 *
 * <p>为什么需要它：压测跑完发现客户端统计 77577 次请求，
 * ticket_grab_record 只落了 35012 条——差了四万多条，但日志里一条告警都没有。
 *
 * <p>根因是线程池用了 {@code DiscardPolicy}：队列满时它<b>静默丢弃</b>，
 * 既不抛异常也不打日志。AsyncConfig 的注释写着「丢弃会打日志 + 计数，可观测」，
 * 那是注释在说谎，不是代码在做事。结果就是压测报告里的成功数被系统性地少算，
 * 而少算多少完全不可知——这比数字小更致命，因为你没法判断该不该信它。
 *
 * <p>所以这里补三件事：提交数、落库数、丢弃数。三个数一对，就知道报告缺了多少。
 * 计数器本身无锁（LongAdder），在抢单主链路上只多一次加法。
 */
@Component
public class GrabRecordMetrics {

    private final LongAdder submitted = new LongAdder();
    private final LongAdder persisted = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private final LongAdder failed = new LongAdder();

    public void markSubmitted() {
        submitted.increment();
    }

    public void markPersisted() {
        persisted.increment();
    }

    public void markDropped() {
        dropped.increment();
    }

    public void markFailed() {
        failed.increment();
    }

    public long submitted() {
        return submitted.sum();
    }

    public long persisted() {
        return persisted.sum();
    }

    public long dropped() {
        return dropped.sum();
    }

    public long failed() {
        return failed.sum();
    }

    /** 重置，压测前调用，避免上一轮的数字混进来。 */
    public void reset() {
        submitted.reset();
        persisted.reset();
        dropped.reset();
        failed.reset();
    }
}
