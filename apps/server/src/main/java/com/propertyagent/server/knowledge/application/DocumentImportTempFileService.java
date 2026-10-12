package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/** 校验并流式落盘到知识文档导入专用目录，同时计算 SHA-256。 */
@Service
public class DocumentImportTempFileService {

    public static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    private final Path root;

    public DocumentImportTempFileService(
            @Value("${app.knowledge.document-import.temp-dir:}") String configuredRoot) {
        String value = configuredRoot == null || configuredRoot.isBlank()
                ? Path.of(System.getProperty("java.io.tmpdir"), "property-agent-document-import").toString()
                : configuredRoot;
        this.root = Path.of(value).toAbsolutePath().normalize();
    }

    public DocumentImportTempFile receive(MultipartFile multipartFile) {
        if (multipartFile == null || multipartFile.isEmpty()) {
            throw invalid("文件为空或无法读取");
        }
        if (multipartFile.getSize() > MAX_FILE_BYTES) {
            throw new BusinessException("FILE_TOO_LARGE", HttpStatus.BAD_REQUEST, "文件大小超过 10 MiB 限制");
        }

        String extension = extensionOf(multipartFile.getOriginalFilename());
        if (!"pdf".equals(extension) && !"docx".equals(extension)) {
            throw new BusinessException("UNSUPPORTED_FORMAT", HttpStatus.BAD_REQUEST, "仅支持 PDF 或 DOCX 文件");
        }

        Path directory = null;
        try {
            ensureRoot();
            directory = createPrivateDirectory();
            String nonce = UUID.randomUUID().toString();
            long ownerPid = ProcessHandle.current().pid();
            long ownerStartedAt = ProcessHandle.current().info().startInstant()
                    .orElse(java.time.Instant.EPOCH).toEpochMilli();
            Files.writeString(directory.resolve("owner.marker"),
                    "property-agent-document-import-v1\n" + ownerPid + "\n" + ownerStartedAt + "\n" + nonce + "\n",
                    java.nio.charset.StandardCharsets.US_ASCII);
            Path payload = directory.resolve("payload.bin");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = 0;
            try (InputStream input = multipartFile.getInputStream();
                 OutputStream output = Files.newOutputStream(payload)) {
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read == 0) continue;
                    size += read;
                    if (size > MAX_FILE_BYTES) {
                        throw new BusinessException("FILE_TOO_LARGE", HttpStatus.BAD_REQUEST,
                                "文件大小超过 10 MiB 限制");
                    }
                    digest.update(buffer, 0, read);
                    output.write(buffer, 0, read);
                }
            }
            if (size == 0) {
                throw invalid("文件为空或无法读取");
            }

            String signatureFormat = inspectSignature(payload);
            if (!extension.equals(signatureFormat)) {
                throw new BusinessException("UNSUPPORTED_FORMAT", HttpStatus.BAD_REQUEST,
                        "文件扩展名与实际格式不一致");
            }
            return new DocumentImportTempFile(root, directory, payload, signatureFormat,
                    HexFormat.of().formatHex(digest.digest()), size, nonce);
        } catch (BusinessException failure) {
            cleanupAfterReceiveFailure(directory);
            throw failure;
        } catch (IOException | NoSuchAlgorithmException failure) {
            cleanupAfterReceiveFailure(directory);
            throw invalid("文件无法安全读取");
        }
    }

    Path root() {
        return root;
    }

    private void ensureRoot() throws IOException {
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(root)) {
            throw new IOException("导入临时目录不安全");
        }
        Files.createDirectories(root);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("导入临时目录不可用");
        }
        setOwnerOnly(root);
    }

    private Path createPrivateDirectory() throws IOException {
        Path directory;
        try {
            directory = Files.createTempDirectory(root, "document-import-",
                    PosixFilePermissions.asFileAttribute(EnumSet.of(
                            PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_EXECUTE)));
        } catch (UnsupportedOperationException ignored) {
            directory = Files.createTempDirectory(root, "document-import-");
            setOwnerOnly(directory);
        }
        return directory.toAbsolutePath().normalize();
    }

    private static void setOwnerOnly(Path path) throws IOException {
        try {
            Files.setPosixFilePermissions(path, EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE));
        } catch (UnsupportedOperationException ignored) {
            // Windows ACL 由操作系统账号边界控制；仍使用本功能独占的临时子目录。
        }
    }

    private static String extensionOf(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) return "";
        int slash = Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\'));
        String name = originalFilename.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String inspectSignature(Path payload) throws IOException {
        try (InputStream input = Files.newInputStream(payload)) {
            byte[] prefix = input.readNBytes(8);
            if (prefix.length >= 5 && prefix[0] == '%' && prefix[1] == 'P'
                    && prefix[2] == 'D' && prefix[3] == 'F' && prefix[4] == '-') {
                return "pdf";
            }
            if (prefix.length >= 4 && prefix[0] == 'P' && prefix[1] == 'K'
                    && ((prefix[2] == 3 && prefix[3] == 4)
                    || (prefix[2] == 5 && prefix[3] == 6)
                    || (prefix[2] == 7 && prefix[3] == 8))) {
                return "docx";
            }
            throw new BusinessException("INVALID_FILE", HttpStatus.BAD_REQUEST, "文件格式签名无效");
        }
    }

    static void deleteTree(Path root, Path directory) throws IOException {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedDirectory = directory.toAbsolutePath().normalize();
        if (!normalizedDirectory.startsWith(normalizedRoot)
                || normalizedDirectory.equals(normalizedRoot)
                || Files.isSymbolicLink(normalizedDirectory)) {
            throw new IOException("拒绝清理导入目录之外的路径");
        }
        Files.walkFileTree(normalizedDirectory, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (exc != null) throw exc;
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void cleanupAfterReceiveFailure(Path directory) {
        if (directory == null) return;
        try {
            deleteTree(directory.getParent(), directory);
        } catch (IOException ignored) {
            // 下次启动由本功能恢复器清理。
        }
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException("INVALID_FILE", HttpStatus.BAD_REQUEST, detail);
    }
}
