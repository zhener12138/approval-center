package com.flowgo.module.export.controller;

import com.flowgo.module.ticket.entity.Ticket;
import com.flowgo.module.ticket.mapper.TicketMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CSV 导出的两个硬约束：BOM 与 RFC 4180 转义。
 *
 * <p>两者都是「不加也能跑，加了才不出丑」的细节：没有 BOM，Excel 打开中文乱码；
 * 不转义逗号，一行标题就把整张表的列错开。这类 bug 不会报错，只会被人截图投诉。
 */
class ExportControllerTest {

    private final TicketMapper ticketMapper = mock(TicketMapper.class);
    private final ExportController controller = new ExportController(ticketMapper);

    private Ticket ticket(long id, String title) {
        Ticket t = new Ticket();
        t.setId(id);
        t.setTicketNo("T20260101120000" + id);
        t.setTitle(title);
        t.setStatus(2);
        t.setPriority(1);
        t.setPoolId(1L);
        t.setOwnerId(null);
        t.setCreatedAt(LocalDateTime.of(2026, 1, 1, 12, 0, 0));
        t.setSlaDueAt(LocalDateTime.of(2026, 1, 1, 14, 0, 0));
        return t;
    }

    @Test
    void startsWithUtf8BomSoExcelReadsChinese() {
        when(ticketMapper.selectList(any())).thenReturn(List.of(ticket(1, "打印机连不上")));

        ResponseEntity<byte[]> resp = controller.exportTickets(null);

        byte[] body = resp.getBody();
        assertEquals((byte) 0xEF, body[0]);
        assertEquals((byte) 0xBB, body[1]);
        assertEquals((byte) 0xBF, body[2]);
    }

    @Test
    void escapesCommasAndQuotesByRfc4180() {
        when(ticketMapper.selectList(any())).thenReturn(List.of(ticket(1, "A,B \"急\"")));

        String text = new String(controller.exportTickets(null).getBody(), StandardCharsets.UTF_8);

        // 含逗号和引号的字段必须整体加引号，内部引号翻倍
        assertTrue(text.contains("\"A,B \"\"急\"\"\""), "实际内容：" + text);
    }

    @Test
    void emptyOwnerIsRenderedAsBlankNotNull() {
        when(ticketMapper.selectList(any())).thenReturn(List.of(ticket(1, "普通标题")));

        String text = new String(controller.exportTickets(null).getBody(), StandardCharsets.UTF_8);

        // 直接拼 null 会写出字符串 "null"，导入回来变成一个叫 null 的处理人
        assertTrue(!text.contains("null"), "实际内容：" + text);
    }
}