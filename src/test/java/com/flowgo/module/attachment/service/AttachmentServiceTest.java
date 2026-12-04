package com.flowgo.module.attachment.service;

import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.attachment.entity.TicketAttachment;
import com.flowgo.module.attachment.mapper.TicketAttachmentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 附件的三条底线：大小上限、原始文件名清洗、读取路径不得越界。
 *
 * <p>第三条最容易漏：入库时文件名已经清洗过，但存储路径是数据库里的一个字符串，
 * 被改库改成 ../../ 就能读任意文件。所以读取时必须再校验一次解析后的绝对路径。
 */
class AttachmentServiceTest {

    private final TicketAttachmentMapper mapper = mock(TicketAttachmentMapper.class);

    @Test
    void rejectsEmptyAndOversizedFile(@TempDir Path root) {
        AttachmentService service = new AttachmentService(mapper, root.toString());

        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BusinessException.class,
                        () -> service.upload(1L, 1L,
                                new MockMultipartFile("f", "a.txt", "text/plain", new byte[0])))
                        .getErrorCode());

        byte[] big = new byte[10 * 1024 * 1024 + 1];
        assertEquals(ErrorCode.BAD_REQUEST,
                assertThrows(BusinessException.class,
                        () -> service.upload(1L, 1L,
                                new MockMultipartFile("f", "a.bin", "application/octet-stream", big)))
                        .getErrorCode());

        verify(mapper, never()).insert(any(TicketAttachment.class));
    }

    @Test
    void sanitizesOriginalNameAndStoresUuid(@TempDir Path root) throws Exception {
        AttachmentService service = new AttachmentService(mapper, root.toString());

        TicketAttachment meta = service.upload(1L, 7L,
                new MockMultipartFile("f", "../../etc/passwd", "text/plain", "hi".getBytes()));

        // 原始名只保留最后一段且不带上跳，落盘名是 UUID
        assertTrue(!meta.getFileName().contains("/"), "实际：" + meta.getFileName());
        assertTrue(!meta.getFileName().contains(".."), "实际：" + meta.getFileName());
        assertTrue(meta.getStoragePath().matches("/\\d{4}/\\d{2}/[0-9a-f]{32}"),
                "实际：" + meta.getStoragePath());
        assertTrue(Files.exists(root.resolve(meta.getStoragePath().substring(1))));
        // sha256 边写边算，28 字节的 'hi' 也要有值
        assertEquals(64, meta.getSha256().length());
    }

    @Test
    void resolveRejectsPathEscapingRoot(@TempDir Path root) {
        AttachmentService service = new AttachmentService(mapper, root.toString());
        TicketAttachment evil = new TicketAttachment();
        evil.setStoragePath("/../../../../etc/passwd");
        when(mapper.selectById(9L)).thenReturn(evil);

        assertEquals(ErrorCode.FORBIDDEN,
                assertThrows(BusinessException.class, () -> service.resolveForRead(9L)).getErrorCode());
    }

    @Test
    void resolveReportsMissingRowAndMissingFile(@TempDir Path root) {
        AttachmentService service = new AttachmentService(mapper, root.toString());

        when(mapper.selectById(1L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND,
                assertThrows(BusinessException.class, () -> service.resolveForRead(1L)).getErrorCode());

        TicketAttachment gone = new TicketAttachment();
        gone.setStoragePath("/2026/01/deadbeef");
        when(mapper.selectById(2L)).thenReturn(gone);
        assertEquals(ErrorCode.NOT_FOUND,
                assertThrows(BusinessException.class, () -> service.resolveForRead(2L)).getErrorCode());
    }
}