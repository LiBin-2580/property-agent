package com.propertyagent.server.knowledge.application;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 单次导入的专用临时文件；文件名不包含客户端提供的原文件名。 */
public final class DocumentImportTempFile implements AutoCloseable {

    private final Path root;
    private final Path directory;
    private final Path payload;
    private final String sourceFormat;
    private final String sha256;
    private final long size;
    private final String recoveryNonce;
    private boolean preserveForRecovery;

    DocumentImportTempFile(Path root, Path directory, Path payload,
                           String sourceFormat, String sha256, long size, String recoveryNonce) {
        this.root = root;
        this.directory = directory;
        this.payload = payload;
        this.sourceFormat = sourceFormat;
        this.sha256 = sha256;
        this.size = size;
        this.recoveryNonce = recoveryNonce;
    }

    public Path payload() { return payload; }
    public Path directory() { return directory; }
    public String sourceFormat() { return sourceFormat; }
    public String sha256() { return sha256; }
    public long size() { return size; }
    public String recoveryNonce() { return recoveryNonce; }

    public void preserveForRecovery() {
        preserveForRecovery = true;
    }

    @Override
    public void close() {
        if (preserveForRecovery) {
            return;
        }
        try {
            DocumentImportTempFileService.deleteTree(root, directory);
        } catch (IOException ignored) {
            // 启动恢复器会在下次启动时重新扫描本功能专用目录。
        }
    }
}
