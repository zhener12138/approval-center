package com.flowgo.module.attachment.controller;

import com.flowgo.common.api.Result;
import com.flowgo.module.attachment.entity.TicketAttachment;
import com.flowgo.module.attachment.service.AttachmentService;
import com.flowgo.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

@Tag(name = "附件")
@RestController
@RequestMapping("/api/v1/tickets/{ticketId}/attachments")
public class AttachmentController {

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @Operation(summary = "上传附件（multipart，单文件 ≤10MB）")
    @PostMapping
    public Result<TicketAttachment> upload(@PathVariable long ticketId,
                                           @RequestParam("file") MultipartFile file) {
        return Result.ok(attachmentService.upload(ticketId, CurrentUser.id(), file));
    }

    @Operation(summary = "附件列表")
    @GetMapping
    public Result<List<TicketAttachment>> list(@PathVariable long ticketId) {
        return Result.ok(attachmentService.listByTicket(ticketId));
    }

    @Operation(summary = "下载附件")
    @GetMapping("/{attachmentId}/content")
    public ResponseEntity<Resource> download(@PathVariable long ticketId,
                                             @PathVariable long attachmentId) {
        TicketAttachment meta = attachmentService.meta(attachmentId);
        Path path = attachmentService.resolveForRead(attachmentId);
        Resource resource = new FileSystemResource(path);
        String contentType = meta.getContentType() == null
                ? MediaType.APPLICATION_OCTET_STREAM_VALUE
                : meta.getContentType();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(meta.getFileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(contentType))
                .body(resource);
    }
}