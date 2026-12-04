package com.flowgo.module.ticket.grab;

import com.flowgo.module.ticket.entity.TicketGrabRecord;
import com.flowgo.module.ticket.mapper.TicketGrabRecordMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 批量落库器的行为约束。
 *
 * <p>这几个用例存在的理由不是「覆盖率好看」，而是压测里真实踩过的坑：
 * 第一版用线程池 + 单条 INSERT，丢弃是静默的，压测报告里的比例全部失真。
 * 所以这里必须锁死两件事——入队要记账，失败也要记账。
 */
class GrabRecordWriterTest {

    private TicketGrabRecord record(long ticketId) {
        TicketGrabRecord r = new TicketGrabRecord();
        r.setTicketId(ticketId);
        r.setAgentId(1001L);
        r.setResult(TicketGrabRecord.RESULT_SUCCESS);
        r.setCostMs(12);
        return r;
    }

    @Test
    void offerCountsSubmittedAndFlushBatches() {
        TicketGrabRecordMapper mapper = mock(TicketGrabRecordMapper.class);
        GrabRecordMetrics metrics = new GrabRecordMetrics();
        GrabRecordWriter writer = new GrabRecordWriter(mapper, metrics);

        for (int i = 1; i <= 3; i++) {
            assertTrue(writer.offer(record(i)));
        }
        assertEquals(3, writer.backlog());
        assertEquals(3, metrics.submitted());

        writer.flush();

        assertEquals(0, writer.backlog());
        assertEquals(3, metrics.persisted());
        assertEquals(0, metrics.dropped());
        verify(mapper, times(1)).insertBatch(anyList());
    }

    @Test
    void flushFailureCountsFailedInsteadOfPersisted() {
        TicketGrabRecordMapper mapper = mock(TicketGrabRecordMapper.class);
        GrabRecordMetrics metrics = new GrabRecordMetrics();
        GrabRecordWriter writer = new GrabRecordWriter(mapper, metrics);

        // 模拟批量插入抛异常：这一批必须记成 failed，不能算 persisted
        doThrow(new RuntimeException("db down")).when(mapper).insertBatch(anyList());
        writer.offer(record(1));
        writer.offer(record(2));
        writer.flush();

        assertEquals(2, metrics.failed());
        assertEquals(0, metrics.persisted());
        // 队列被排空了，不会反复重试同一批把线程卡死
        assertEquals(0, writer.backlog());
    }

    @Test
    void shutdownDrainsRemainingRecords() {
        TicketGrabRecordMapper mapper = mock(TicketGrabRecordMapper.class);
        GrabRecordMetrics metrics = new GrabRecordMetrics();
        GrabRecordWriter writer = new GrabRecordWriter(mapper, metrics);

        writer.offer(record(1));
        writer.offer(record(2));
        writer.shutdown();

        assertEquals(0, writer.backlog());
        assertEquals(2, metrics.persisted());
    }

    @Test
    void metricsKeepSubmitAndPersistSeparate() {
        GrabRecordMetrics metrics = new GrabRecordMetrics();
        metrics.markSubmitted();
        metrics.markSubmitted();
        metrics.markPersisted();

        assertEquals(2, metrics.submitted());
        assertEquals(1, metrics.persisted());
        // 提交与落库的差额必须能被看见：这正是第一版丢掉的那一半数据
        assertEquals(1, metrics.submitted() - metrics.persisted());

        metrics.reset();
        assertEquals(0, metrics.submitted());
        assertEquals(0, metrics.persisted());
    }
}