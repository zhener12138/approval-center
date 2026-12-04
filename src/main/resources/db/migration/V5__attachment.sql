-- V5：附件表
--
-- 单独一个迁移而不是塞进 V2：V2 已经跑过且已在 flyway_schema_history 里登记，
-- 改历史脚本会让 validate-on-migrate 直接失败（checksum 不匹配）。
-- 这是迁移工具的铁律：已执行的脚本只读，要改就追加新版本。
CREATE TABLE ticket_attachment (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id     BIGINT       NOT NULL,
    file_name     VARCHAR(150) NOT NULL COMMENT '用户看到的原始文件名',
    storage_path  VARCHAR(255) NOT NULL COMMENT '磁盘相对路径，UUID 命名',
    size_bytes    BIGINT       NOT NULL,
    content_type  VARCHAR(100) DEFAULT NULL,
    sha256        CHAR(64)     DEFAULT NULL COMMENT '用于识别重复上传',
    uploader_id   BIGINT       NOT NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_attach_ticket (ticket_id, id),
    KEY idx_attach_sha (sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单附件元数据（文件本体在本地磁盘）';