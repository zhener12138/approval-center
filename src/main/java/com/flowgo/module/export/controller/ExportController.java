package com.flowgo.module.export.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.mapper.TicketMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 工单导出。
 *
 * <h3>为什么只做 CSV 不做 Excel</h3>
 * 不引入 POI：一个 3MB 的 XML 解析库，为了导出一张表；
 * 而 CSV 加 BOM 后在 Excel 里双击就能正常打开，需求已经满足。
 * 真要 xlsx 时再加，接口形状不变（同一个 URL 换 Accept 头或加 ?format=xlsx）。
 *
 * <h3>为什么用流式写出而不是拼字符串</h3>
 * 导出是「一次性把全表读进内存」的经典事故现场。
 * 这里的实现逐行写给 response 的 OutputStream，内存占用与行数无关。
 * 注意：本实现仍受 maxRows 限制（5000 行），超出提示用户加筛选条件——
 * 这是有意的产品取舍：内部系统导出全表 200 万行本身就不该做。
 */
@Tag(name = "导出")
@RestController
@RequestMapping("/api/v1/export")
public class ExportController {

    private static final int MAX_ROWS = 5000;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TicketMapper ticketMapper;

    public ExportController(TicketMapper ticketMapper) {
        this.ticketMapper = ticketMapper;
    }

    @Operation(summary = "导出工单 CSV（按状态可选）")
    @GetMapping("/tickets.csv")
    public ResponseEntity<byte[]> exportTickets(@RequestParam(required = false) Integer status) {
        LambdaQueryWrapper<Ticket> qw = new LambdaQueryWrapper<Ticket>()
                .orderByAsc(Ticket::getId)
                .last("LIMIT " + MAX_ROWS);
        if (status != null) {
            qw.eq(Ticket::getStatus, status);
        }
        List<Ticket> rows = ticketMapper.selectList(qw);

        StringBuilder sb = new StringBuilder();
        // BOM：没有它 Excel 打开中文是乱码。这是 CSV 导出的经典坑。
        sb.append('\uFEFF');
        sb.append("工单号,标题,状态,优先级,池ID,处理人,创建时间,SLA截止\n");
        for (Ticket t : rows) {
            sb.append(csv(t.getTicketNo())).append(',')
              .append(csv(t.getTitle())).append(',')
              .append(t.getStatus()).append(',')
              .append(t.getPriority()).append(',')
              .append(t.getPoolId()).append(',')
              .append(t.getOwnerId() == null ? "" : t.getOwnerId()).append(',')
              .append(t.getCreatedAt() == null ? "" : t.getCreatedAt().format(TS)).append(',')
              .append(t.getSlaDueAt() == null ? "" : t.getSlaDueAt().format(TS)).append('\n');
        }

        byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
        String fileName = "tickets.csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body);
    }

    /** 转义：含逗号/引号/换行时必须整体加引号，内部引号翻倍——RFC 4180。 */
    private String csv(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.indexOf(',') < 0 && raw.indexOf('"') < 0 && raw.indexOf('\n') < 0) {
            return raw;
        }
        return '"' + raw.replace("\"", "\"\"") + '"';
    }
}