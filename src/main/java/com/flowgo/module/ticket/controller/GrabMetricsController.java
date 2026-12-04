package com.flowgo.module.ticket.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.ticket.grab.GrabRecordMetrics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 抢单记录（观测数据）的收发对账接口。
 *
 * <p>存在的唯一理由：ticket_grab_record 里的条数<b>不等于</b>实际抢单次数。
 * 它是异步写、队列满即丢的。压测报告必须同时给出「提交 / 落库 / 丢弃」三个数，
 * 否则「成功 3995 次」这种结论就没有分母，别人一问就露。
 */
@Tag(name = "压测对账", description = "抢单记录提交/落库/丢弃计数")
@RestController
@RequestMapping("/api/v1/metrics")
public class GrabMetricsController {

    private final GrabRecordMetrics metrics;

    public GrabMetricsController(GrabRecordMetrics metrics) {
        this.metrics = metrics;
    }

    @Operation(summary = "抢单记录计数快照")
    @GetMapping("/grab-records")
    public Result<Map<String, Object>> snapshot() {
        Map<String, Object> body = new LinkedHashMap<>();
        long submitted = metrics.submitted();
        long persisted = metrics.persisted();
        long dropped = metrics.dropped();
        long failed = metrics.failed();
        body.put("submitted", submitted);
        body.put("persisted", persisted);
        body.put("dropped", dropped);
        body.put("failed", failed);
        body.put("unaccounted", submitted - persisted - dropped - failed);
        body.put("persistRate", submitted == 0 ? 0.0
                : Math.round(persisted * 10000.0 / submitted) / 100.0);
        return Result.ok(body);
    }

    @Operation(summary = "清零计数（压测前调用）")
    @PostMapping("/grab-records/reset")
    public Result<Void> reset() {
        metrics.reset();
        return Result.ok(null);
    }
}
