package com.flowgo.module.ticket.grab;

import com.flowgo.module.ticket.entity.TicketGrabRecord;
import com.flowgo.module.ticket.mapper.TicketGrabRecordMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 抢单记录的批量落库器。
 *
 * <h3>为什么不用「线程池 + 单条 INSERT」</h3>
 * 第一版是这么做的：{@code grabRecordExecutor.execute(() -> mapper.insert(record))}。
 * 800 坐席压 30 秒的实测结果——提交 77922 条，只落库 34646 条，
 * 持久化率 44%。差的那四万多条不是插失败，是线程池队列（容量 2000）
 * 被瞬间打满后按 DiscardPolicy 静默丢掉了。
 *
 * <p>问题不在「丢」，而在这个设计把「写出速率」和「请求速率」绑在一起了：
 * 请求一秒钟来 2600 次，单条 INSERT 最多也就 800 行/秒量级，
 * 队列永远是满的，丢掉的是大头而不是零头。观测数据被系统性少算一半，
 * 压测报告里的每个比例都失真。
 *
 * <h3>现在怎么做</h3>
 * 生产者只做一次 {@code queue.offer()}（无锁、非阻塞、纳秒级），
 * 消费者每 200ms 把队列排空，一条 SQL 批量插入 500 行。
 * 写入能力从「每秒几百条」变成「每秒几万条」，队列基本不会再满。
 *
 * <p>队列仍然有界（20 万），满了还是丢——但这是最后一道保险，不是常态。
 * 丢掉多少由 {@link GrabRecordMetrics#dropped()} 记账，报告里必须写出来。
 */
@Component
public class GrabRecordWriter {

    private static final Logger log = LoggerFactory.getLogger(GrabRecordWriter.class);

    /** 队列容量。按 2000 QPS × 60 秒的最坏情况留两倍余量。 */
    private static final int QUEUE_CAPACITY = 200_000;

    /** 单批最大行数。太大容易撞 max_allowed_packet，太小则往返次数压不下来。 */
    private static final int BATCH_SIZE = 500;

    private final BlockingQueue<TicketGrabRecord> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final TicketGrabRecordMapper mapper;
    private final GrabRecordMetrics metrics;

    public GrabRecordWriter(TicketGrabRecordMapper mapper, GrabRecordMetrics metrics) {
        this.mapper = mapper;
        this.metrics = metrics;
    }

    /**
     * 入队。非阻塞——抢单主链路绝不等观测数据。
     *
     * <p>返回 false 表示队列满已丢弃，调用方不需要处理（记录不影响业务结果），
     * 但计数必须记，否则统计口径又变成黑盒。
     */
    public boolean offer(TicketGrabRecord record) {
        boolean accepted = queue.offer(record);
        if (accepted) {
            metrics.markSubmitted();
        } else {
            metrics.markDropped();
        }
        return accepted;
    }

    /** 当前积压深度，压测时用来判断是否追赶不上。 */
    public int backlog() {
        return queue.size();
    }

    /**
     * 定时排空。
     *
     * <p>200ms 一次而不是「攒够 500 条再写」：后者在低压时会让记录迟迟不落库，
     * 压测结束后查库看不到数据，容易误判成写失败。定时刷不依赖流量。
     */
    @Scheduled(fixedDelay = 200L, initialDelay = 1000L)
    public void flush() {
        List<TicketGrabRecord> batch = new ArrayList<>(BATCH_SIZE);
        queue.drainTo(batch, BATCH_SIZE);
        while (!batch.isEmpty()) {
            writeBatch(batch);
            batch = new ArrayList<>(BATCH_SIZE);
            queue.drainTo(batch, BATCH_SIZE);
        }
    }

    private void writeBatch(List<TicketGrabRecord> batch) {
        try {
            mapper.insertBatch(batch);
            for (int i = 0; i < batch.size(); i++) {
                metrics.markPersisted();
            }
        } catch (RuntimeException ex) {
            for (int i = 0; i < batch.size(); i++) {
                metrics.markFailed();
            }
            log.warn("批量写抢单记录失败，本批 {} 条丢弃", batch.size(), ex);
        }
    }

    /** 停机前把队列里剩下的写完，否则最后几秒的数据白跑。 */
    @PreDestroy
    public void shutdown() {
        int remaining = queue.size();
        if (remaining > 0) {
            log.info("停机前排空抢单记录队列，剩余 {} 条", remaining);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!queue.isEmpty() && System.nanoTime() < deadline) {
            List<TicketGrabRecord> batch = new ArrayList<>(BATCH_SIZE);
            queue.drainTo(batch, BATCH_SIZE);
            if (!batch.isEmpty()) {
                writeBatch(batch);
            }
        }
    }
}
