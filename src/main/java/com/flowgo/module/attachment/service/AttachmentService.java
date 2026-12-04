package com.flowgo.module.attachment.service;

import com.flowgo.common.api.BusinessException;
import com.flowgo.common.api.ErrorCode;
import com.flowgo.module.attachment.entity.TicketAttachment;
import com.flowgo.module.attachment.mapper.TicketAttachmentMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * 附件服务：本地磁盘存储。
 *
 * <h3>为什么不用 OSS</h3>
 * 这是内部系统，附件最大 10MB、每天几十个，OSS 的收益（无限容量、CDN）用不上，
 * 却要引入 AK/SK 管理与网络依赖。用本地磁盘 + 路径按年月分目录，
 * 单机撑到几百万个文件没问题；真要多实例，把 root 指向共享存储即可，代码不用改。
 *
 * <h3>为什么文件名不用原始名</h3>
 * 原始文件名可能重名、可能带路径穿越字符（../../etc/passwd）、可能是中文导致编码问题。
 * 存储用 UUID，原始名只记在库里给用户看——这是最低成本的防穿越手段。
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);
    private static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final DateTimeFormatter DIR_FMT = DateTimeFormatter.ofPattern("yyyy/MM");

    private final TicketAttachmentMapper attachmentMapper;
    private final Path root;

    public AttachmentService(TicketAttachmentMapper attachmentMapper,
                             @Value("${app.attachment.root:./data/attachments}") String rootDir) {
        this.attachmentMapper = attachmentMapper;
        this.root = Paths.get(rootDir).toAbsolutePath().normalize();
    }

    public TicketAttachment upload(long ticketId, long uploaderId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "文件为空");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "单个附件不得超过 10MB");
        }

        String relDir = LocalDate.now().format(DIR_FMT);
        String storedName = UUID.randomUUID().toString().replace("-", "");
        Path dir = root.resolve(relDir);
        Path target = dir.resolve(storedName);

        String sha256;
        try {
            Files.createDirectories(dir);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = file.getInputStream();
                 DigestInputStream dis = new DigestInputStream(in, md)) {
                Files.copy(dis, target, StandardCopyOption.REPLACE_EXISTING);
            }
            sha256 = HexFormat.of().formatHex(md.digest());
        } catch (IOException | NoSuchAlgorithmException ex) {
            // 落盘失败要明确报出来：静默吞掉会让用户以为传成功了，
            // 等审核时发现附件没了，比现在报错难查得多。
            log.error("附件落盘失败，ticketId={}", ticketId, ex);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "附件保存失败");
        }

        TicketAttachment meta = new TicketAttachment();
        meta.setTicketId(ticketId);
        meta.setFileName(sanitizeName(file.getOriginalFilename()));
        meta.setStoragePath("/" + relDir + "/" + storedName);
        meta.setSizeBytes(file.getSize());
        meta.setContentType(file.getContentType());
        meta.setSha256(sha256);
        meta.setUploaderId(uploaderId);
        attachmentMapper.insert(meta);
        return meta;
    }

    public List<TicketAttachment> listByTicket(long ticketId) {
        return attachmentMapper.listByTicket(ticketId);
    }

    /**
     * 取出真实文件路径。
     *
     * <p>必须校验解析后的路径仍在 root 之下：即使入库时已经清洗过文件名，
     * 存储路径也可能被人工改库改坏。多一次 startsWith 判断的成本是零，
     * 漏掉的代价是任意文件读取。
     */
    public Path resolveForRead(long attachmentId) {
        TicketAttachment meta = attachmentMapper.selectById(attachmentId);
        if (meta == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "附件不存在");
        }
        Path target = root.resolve(meta.getStoragePath().replaceFirst("^/", "")).normalize();
        if (!target.startsWith(root)) {
            log.error("附件路径越界，attachmentId={}, path={}", attachmentId, target);
            throw new BusinessException(ErrorCode.FORBIDDEN, "附件路径非法");
        }
        if (!Files.isReadable(target)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "附件文件已丢失");
        }
        return target;
    }

    public TicketAttachment meta(long attachmentId) {
        TicketAttachment meta = attachmentMapper.selectById(attachmentId);
        if (meta == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "附件不存在");
        }
        return meta;
    }

    /** 只保留最后一段，去掉任何路径分隔符与上跳。 */
    private String sanitizeName(String original) {
        if (original == null || original.isBlank()) {
            return "unnamed";
        }
        String name = original.replace('\\', '/');
        int idx = name.lastIndexOf('/');
        if (idx >= 0) {
            name = name.substring(idx + 1);
        }
        name = name.replace("..", "_");
        return name.length() > 120 ? name.substring(0, 120) : name;
    }
}