package com.propertyagent.server.knowledge.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Semaphore;

/** 在受限、可强制终止的独立 JVM 中解析 PDF/DOCX。 */
@Component
public class DocumentImportParserProcess {

    private static final Logger log = LoggerFactory.getLogger(DocumentImportParserProcess.class);

    public static final String CHILD_MARKER = "--property-agent-document-import-parser-v1";
    static final String MAIN_CLASS = "com.propertyagent.server.knowledge.application.DocumentImportParserMain";
    private static final Duration EXIT_CONFIRMATION = Duration.ofSeconds(5);
    private static final Semaphore PARSER_SLOT = new Semaphore(1);
    private final Duration parseTimeout;

    public DocumentImportParserProcess(
            @Value("${app.knowledge.document-import.parse-timeout-ms:8000}") long parseTimeoutMs) {
        this.parseTimeout = Duration.ofMillis(Math.max(1, parseTimeoutMs));
    }

    public String parse(DocumentImportTempFile tempFile) {
        return parse(tempFile, parseTimeout);
    }

    public String parse(DocumentImportTempFile tempFile, DocumentImportRequestBudget budget) {
        long available = budget.remainingMillis() - EXIT_CONFIRMATION.toMillis() - 2_000;
        long requestBoundedTimeout = Math.min(parseTimeout.toMillis(), available);
        if (requestBoundedTimeout < 1) {
            throw new DocumentImportProcessingException("PARSE_TIMEOUT", 409,
                    "导入处理剩余时间不足，未启动解析进程", null);
        }
        return parse(tempFile, Duration.ofMillis(requestBoundedTimeout));
    }

    private String parse(DocumentImportTempFile tempFile, Duration timeout) {
        if (!PARSER_SLOT.tryAcquire()) {
            throw new DocumentImportProcessingException("IMPORT_BUSY", 409,
                    "文档解析进程繁忙，请稍后重试", null);
        }
        try {
            return parseInChild(tempFile, timeout);
        } finally {
            PARSER_SLOT.release();
        }
    }

    private String parseInChild(DocumentImportTempFile tempFile, Duration timeout) {
        Path result = tempFile.directory().resolve("parser-result.bin");
        long parentPid = ProcessHandle.current().pid();
        long parentStartedAt = ProcessHandle.current().info().startInstant()
                .orElse(Instant.EPOCH).toEpochMilli();
        String nonce = tempFile.recoveryNonce();
        List<String> command = command(tempFile, result, nonce, parentPid, parentStartedAt);
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(tempFile.directory().toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().clear();
            process = builder.start();
        } catch (IOException failure) {
            log.error("ops_alert event=knowledge_document_import_parser status=start_failed failureType={}",
                    failure.getClass().getSimpleName());
            throw new DocumentImportProcessingException("IMPORT_STORAGE_FAILED", 500,
                    "文档解析进程无法启动", failure);
        }

        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                if (!process.waitFor(EXIT_CONFIRMATION.toMillis(), TimeUnit.MILLISECONDS)) {
                    tempFile.preserveForRecovery();
                    throw new DocumentImportProcessingException("PARSE_TIMEOUT", 409,
                            "文档解析超时，解析进程尚未确认退出", null);
                }
                throw new DocumentImportProcessingException("PARSE_TIMEOUT", 409,
                        "文档解析超时，已终止解析进程", null);
            }
            if (!Files.isRegularFile(result)) {
                log.error("ops_alert event=knowledge_document_import_parser status=result_missing exitCode={}",
                        process.exitValue());
            }
            return readResult(result, process.exitValue());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            try {
                if (!process.waitFor(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS)) {
                    tempFile.preserveForRecovery();
                }
            } catch (InterruptedException secondInterrupt) {
                Thread.currentThread().interrupt();
                tempFile.preserveForRecovery();
            }
            throw new DocumentImportProcessingException("PARSE_TIMEOUT", 409,
                    "文档解析被中断", interrupted);
        } catch (IOException failure) {
            throw new DocumentImportProcessingException("IMPORT_STORAGE_FAILED", 500,
                    "文档解析结果不可用", failure);
        }
    }

    private static String readResult(Path result, int exitCode) throws IOException {
        if (!Files.isRegularFile(result)) {
            throw new DocumentImportProcessingException("IMPORT_STORAGE_FAILED", 500,
                    "文档解析结果不可用", null);
        }
        try (DataInputStream input = new DataInputStream(Files.newInputStream(result))) {
            int parserCode = input.readInt();
            if (exitCode != 0 || parserCode != 0) {
                throw switch (parserCode) {
                    case 1 -> new DocumentImportProcessingException("INVALID_FILE", 400,
                            "文件结构损坏或不受支持", null);
                    case 2 -> new DocumentImportProcessingException("ENCRYPTED_FILE", 400,
                            "不支持加密文档", null);
                    case 3 -> new DocumentImportProcessingException("NO_TEXT_EXTRACTED", 400,
                            "文件中没有可提取文本", null);
                    case 4 -> new DocumentImportProcessingException("PARSE_RESOURCE_LIMIT", 400,
                            "文件超出解析资源限制", null);
                    default -> new DocumentImportProcessingException("IMPORT_STORAGE_FAILED", 500,
                            "文档解析失败", null);
                };
            }
            byte[] content = input.readNBytes(8 * 1024 * 1024 + 1);
            if (content.length == 0 || content.length > 8 * 1024 * 1024) {
                throw new DocumentImportProcessingException("PARSE_RESOURCE_LIMIT", 400,
                        "提取文本超出允许大小", null);
            }
            String text = new String(content, java.nio.charset.StandardCharsets.UTF_8).replace("\u0000", "");
            if (text.isBlank()) {
                throw new DocumentImportProcessingException("NO_TEXT_EXTRACTED", 400,
                        "文件中没有可提取文本", null);
            }
            return text;
        }
    }

    private static List<String> command(DocumentImportTempFile tempFile, Path result, String nonce,
                                        long parentPid, long parentStartedAt) {
        List<String> args = new ArrayList<>();
        args.add(javaExecutable());
        args.add("-Xmx192m");
        args.add("-XX:MaxMetaspaceSize=96m");
        args.add("-Djava.awt.headless=true");

        Path executableJar = executableJarFromCommand();
        if (executableJar != null) {
            args.add("-Dloader.main=" + MAIN_CLASS);
            args.add("-jar");
            args.add(executableJar.toString());
        } else {
            args.add("-cp");
            args.add(System.getProperty("surefire.test.class.path",
                    System.getProperty("java.class.path", "")));
            args.add(MAIN_CLASS);
        }
        args.add(CHILD_MARKER);
        args.add(nonce);
        args.add(Long.toString(parentPid));
        args.add(Long.toString(parentStartedAt));
        args.add(tempFile.directory().toAbsolutePath().normalize().toString());
        args.add(tempFile.payload().toAbsolutePath().normalize().toString());
        args.add(tempFile.sourceFormat());
        args.add(result.toAbsolutePath().normalize().toString());
        return args;
    }

    static Path executableJarFromCommand() {
        String command = System.getProperty("sun.java.command", "").strip();
        String first;
        if (command.startsWith("\"")) {
            int end = command.indexOf('"', 1);
            if (end < 0) return null;
            first = command.substring(1, end);
        } else {
            int end = command.indexOf(' ');
            first = end < 0 ? command : command.substring(0, end);
        }
        try {
            Path path = Path.of(first).toAbsolutePath().normalize();
            if (!path.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")
                    || !Files.isRegularFile(path)) return null;
            try (JarFile jar = new JarFile(path.toFile())) {
                String startClass = jar.getManifest() == null ? null
                        : jar.getManifest().getMainAttributes().getValue("Start-Class");
                return "com.propertyagent.server.PropertyAgentServerApplication".equals(startClass)
                        ? path : null;
            }
        } catch (RuntimeException ignored) {
            return null;
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String javaExecutable() {
        String executable = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", executable).toString();
    }
}
