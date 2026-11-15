package com.propertyagent.server.knowledge.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 启动时只恢复带有本功能私有标记、且所有者进程已确认退出的临时目录。 */
@Component
public class DocumentImportTempRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(DocumentImportTempRecoveryService.class);
    private static final int MAX_LINUX_COMMAND_LINE_BYTES = 128 * 1024;
    private final DocumentImportTempFileService tempFiles;

    public DocumentImportTempRecoveryService(DocumentImportTempFileService tempFiles) {
        this.tempFiles = tempFiles;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverAtStartup() {
        Path root = tempFiles.root();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(root)) return;
        try (var directories = Files.list(root)) {
            directories.filter(path -> path.getFileName().toString().startsWith("document-import-"))
                    .forEach(this::recoverOne);
        } catch (IOException failure) {
            log.error("ops_alert event=knowledge_document_import_temp_recovery status=scan_failed");
        }
    }

    private void recoverOne(Path directory) {
        try {
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(directory)
                    || !directory.toAbsolutePath().normalize().startsWith(tempFiles.root())) return;
            Path marker = directory.resolve("owner.marker");
            if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(marker)) return;
            List<String> values = Files.readAllLines(marker, java.nio.charset.StandardCharsets.US_ASCII);
            if (values.size() != 4 || !"property-agent-document-import-v1".equals(values.get(0))) return;
            long ownerPid = Long.parseLong(values.get(1));
            long ownerStartedAt = Long.parseLong(values.get(2));
            String nonce = values.get(3);
            if (!DocumentImportProcessIdentity.isCanonicalUuid(nonce)) return;

            ProcessHandle owner = ProcessHandle.of(ownerPid).orElse(null);
            // 启动时刻跨 JVM 来源存在精度差异；存活 PID 一律视为 owner 仍有效。
            if (owner != null && owner.isAlive()) return;

            boolean confirmed = terminateMatchingParser(directory, nonce, ownerPid, ownerStartedAt);
            if (!confirmed) {
                log.error("ops_alert event=knowledge_document_import_temp_recovery status=child_exit_unconfirmed");
                return;
            }
            DocumentImportTempFileService.deleteTree(tempFiles.root(), directory);
        } catch (Exception ignored) {
            log.error("ops_alert event=knowledge_document_import_temp_recovery status=cleanup_failed");
        }
    }

    private boolean terminateMatchingParser(Path directory, String nonce, long ownerPid, long ownerStartedAt)
            throws IOException, InterruptedException, java.util.concurrent.ExecutionException,
            java.util.concurrent.TimeoutException {
        Boolean identityResult = terminateFromIdentityFile(directory, nonce, ownerPid, ownerStartedAt);
        if (identityResult != null) return identityResult;

        boolean identityUnavailable = false;
        for (ProcessHandle process : ProcessHandle.allProcesses().toList()) {
            ProcessIdentity identity = identify(process, directory, nonce, ownerPid, ownerStartedAt);
            if (identity == ProcessIdentity.UNKNOWN) {
                identityUnavailable = true;
                continue;
            }
            if (identity != ProcessIdentity.MATCH) continue;
            process.destroyForcibly();
            if (!process.onExit().get(Duration.ofSeconds(5).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)
                    .isAlive()) continue;
            return false;
        }
        // 仍有 Java 进程但系统不提供参数时，不能断言它不是本次解析子进程。
        if (identityUnavailable) return false;
        // 复查，避免在枚举期间刚好启动/重排的匹配进程漏过。
        for (ProcessHandle process : ProcessHandle.allProcesses().toList()) {
            ProcessIdentity identity = identify(process, directory, nonce, ownerPid, ownerStartedAt);
            if (identity != ProcessIdentity.NO_MATCH) return false;
        }
        return true;
    }

    /** 返回 null 表示子进程尚未写入身份文件，调用方再按专用命令参数检查。 */
    private Boolean terminateFromIdentityFile(Path directory, String expectedNonce,
                                              long ownerPid, long ownerStartedAt)
            throws IOException, InterruptedException, java.util.concurrent.ExecutionException,
            java.util.concurrent.TimeoutException {
        Path identityFile = directory.resolve("parser.identity");
        if (!Files.exists(identityFile, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(identityFile, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(identityFile)) return false;
        List<String> values = Files.readAllLines(identityFile, java.nio.charset.StandardCharsets.US_ASCII);
        if (values.isEmpty()) return false;
        if (DocumentImportProcessIdentity.V1_HEADER.equals(values.get(0))) {
            return terminateV1Identity(values, directory, expectedNonce, ownerPid, ownerStartedAt);
        }
        if (DocumentImportProcessIdentity.V2_HEADER.equals(values.get(0))) {
            return terminateV2Identity(values, directory, expectedNonce, ownerPid, ownerStartedAt);
        }
        return false;
    }

    private boolean terminateV1Identity(List<String> values, Path directory, String expectedNonce,
                                        long ownerPid, long ownerStartedAt)
            throws InterruptedException, java.util.concurrent.ExecutionException,
            java.util.concurrent.TimeoutException {
        if (values.size() != 4 || !expectedNonce.equals(values.get(3))) return false;
        long parserPid = parseIdentityLong(values.get(1), true);
        long parserStartedAt = parseIdentityLong(values.get(2), false);
        ProcessHandle parser = ProcessHandle.of(parserPid).orElse(null);
        if (parser == null || !parser.isAlive()) return true;
        if (parser.info().startInstant().isEmpty()) {
            log.error("ops_alert event=knowledge_document_import_temp_recovery status=identity_unconfirmed stage=parser_start_time");
            return false;
        }
        // V1 has no native token to distinguish PID reuse from epoch rounding; mismatch is ambiguous.
        if (!sameStart(parser, parserStartedAt)) return false;
        // 私有文件中的 PID/时间戳可能在精度窗口内被复用；只有存活进程自身
        // 命令行完整匹配专用标记、nonce、父进程和全部临时路径时才允许终止。
        ProcessIdentity identity = identify(parser, directory, expectedNonce, ownerPid, ownerStartedAt);
        if (identity != ProcessIdentity.MATCH) {
            log.error("ops_alert event=knowledge_document_import_temp_recovery status=identity_unconfirmed stage=parser_command identity={}",
                    identity);
            return false;
        }
        return terminateAndConfirm(parser);
    }

    private boolean terminateV2Identity(List<String> values, Path directory, String expectedNonce,
                                        long ownerPid, long ownerStartedAt)
            throws InterruptedException, java.util.concurrent.ExecutionException,
            java.util.concurrent.TimeoutException {
        if (values.size() != 5 || !expectedNonce.equals(values.get(3))
                || !DocumentImportProcessIdentity.isLinux()) return false;
        long parserPid = parseIdentityLong(values.get(1), true);
        parseIdentityLong(values.get(2), false); // Epoch milliseconds remain diagnostic metadata in V2.
        var expectedToken = DocumentImportProcessIdentity.parseToken(values.get(4));
        if (expectedToken.isEmpty()) return false;
        ProcessHandle parser = ProcessHandle.of(parserPid).orElse(null);
        if (parser == null || !parser.isAlive()) return true;
        if (!expectedToken.equals(DocumentImportProcessIdentity.read(parserPid))) return false;

        // The native token is the stable PID-reuse check; still require the complete parser argv.
        ProcessIdentity identity = identifyFromLinuxProc(parser, directory, expectedNonce,
                ownerPid, ownerStartedAt, false);
        if (identity != ProcessIdentity.MATCH) {
            log.error("ops_alert event=knowledge_document_import_temp_recovery status=identity_unconfirmed stage=parser_command identity={}",
                    identity);
            return false;
        }
        if (!parser.isAlive()) return true;
        // Re-read immediately before termination so a PID reused during argv validation is preserved.
        if (!expectedToken.equals(DocumentImportProcessIdentity.read(parserPid))) return false;
        if (!parser.isAlive()) return true;
        return terminateAndConfirm(parser);
    }

    private boolean terminateAndConfirm(ProcessHandle parser)
            throws InterruptedException, java.util.concurrent.ExecutionException, java.util.concurrent.TimeoutException {
        boolean terminationRequested = parser.destroyForcibly();
        ProcessHandle exited = parser.onExit().get(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
        boolean exitConfirmed = !exited.isAlive();
        if (!exitConfirmed) {
            log.error("ops_alert event=knowledge_document_import_temp_recovery status=child_exit_unconfirmed stage=parser_exit termination_requested={}",
                    terminationRequested);
        }
        return exitConfirmed;
    }

    private static long parseIdentityLong(String value, boolean positive) {
        var parsed = DocumentImportProcessIdentity.parseNonNegativeDecimal(value);
        if (parsed.isEmpty() || (positive && parsed.getAsLong() == 0)) {
            throw new IllegalArgumentException("Malformed process identity number");
        }
        return parsed.getAsLong();
    }

    static boolean matches(ProcessHandle process, Path directory, String nonce,
                           long ownerPid, long ownerStartedAt) {
        return identify(process, directory, nonce, ownerPid, ownerStartedAt) == ProcessIdentity.MATCH;
    }

    static ProcessIdentity identify(ProcessHandle process, Path directory, String nonce,
                                    long ownerPid, long ownerStartedAt) {
        var info = process.info();
        String executable = info.command().orElse(null);
        if (executable != null && !isJavaExecutable(executable)) return ProcessIdentity.NO_MATCH;
        String[] args = info.arguments().orElse(null);
        if (executable == null || args == null || args.length == 0) {
            if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux")) {
                return identifyFromLinuxProc(process, directory, nonce, ownerPid, ownerStartedAt);
            }
            return identifyFromWindowsCommandLine(process, directory, nonce, ownerPid, ownerStartedAt, executable);
        }
        return matchesParserArguments(args, directory, nonce, ownerPid, ownerStartedAt)
                ? ProcessIdentity.MATCH : ProcessIdentity.NO_MATCH;
    }

    /** Linux 容器可能不给 ProcessHandle.Info 暴露参数；从 /proc 读取完整 argv 并复核进程启动时间。 */
    private static ProcessIdentity identifyFromLinuxProc(ProcessHandle process, Path directory, String nonce,
                                                         long ownerPid, long ownerStartedAt) {
        return identifyFromLinuxProc(process, directory, nonce, ownerPid, ownerStartedAt, true);
    }

    private static ProcessIdentity identifyFromLinuxProc(ProcessHandle process, Path directory, String nonce,
                                                         long ownerPid, long ownerStartedAt,
                                                         boolean requireStableProcessHandleStart) {
        long processStartedAt = process.info().startInstant().map(Instant::toEpochMilli).orElse(Long.MIN_VALUE);
        if (requireStableProcessHandleStart && processStartedAt == Long.MIN_VALUE) return ProcessIdentity.UNKNOWN;
        if (!process.isAlive()) return ProcessIdentity.NO_MATCH;
        Path processDirectory = Path.of("/proc", Long.toString(process.pid()));
        try {
            Path executableLink = processDirectory.resolve("exe");
            if (!Files.isSymbolicLink(executableLink)) return ProcessIdentity.UNKNOWN;
            String executable = Files.readSymbolicLink(executableLink).toString();
            if (!isJavaExecutable(executable)) return ProcessIdentity.NO_MATCH;

            byte[] commandLine = Files.readAllBytes(processDirectory.resolve("cmdline"));
            if (commandLine.length == 0 || commandLine.length > MAX_LINUX_COMMAND_LINE_BYTES) {
                return ProcessIdentity.UNKNOWN;
            }
            String[] arguments = parseLinuxCommandLine(commandLine);
            if (!process.isAlive()) return ProcessIdentity.NO_MATCH;
            if (requireStableProcessHandleStart && !sameStart(process, processStartedAt)) {
                return ProcessIdentity.UNKNOWN;
            }
            return matchesParserArguments(arguments, directory, nonce, ownerPid, ownerStartedAt)
                    ? ProcessIdentity.MATCH : ProcessIdentity.NO_MATCH;
        } catch (IOException | SecurityException | IllegalArgumentException failure) {
            return ProcessIdentity.UNKNOWN;
        }
    }

    private static String[] parseLinuxCommandLine(byte[] commandLine) throws IOException {
        List<String> arguments = new ArrayList<>();
        java.nio.charset.Charset encoding = java.nio.charset.Charset.forName(
                System.getProperty("sun.jnu.encoding", StandardCharsets.UTF_8.name()));
        int start = 0;
        for (int index = 0; index < commandLine.length; index++) {
            if (commandLine[index] != 0) continue;
            if (index > start) {
                arguments.add(decodeLinuxArgument(commandLine, start, index - start, encoding));
            }
            start = index + 1;
        }
        if (start < commandLine.length) {
            arguments.add(decodeLinuxArgument(commandLine, start, commandLine.length - start, encoding));
        }
        return arguments.toArray(String[]::new);
    }

    private static String decodeLinuxArgument(byte[] commandLine, int start, int length,
                                              java.nio.charset.Charset encoding) throws IOException {
        return encoding.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(commandLine, start, length)).toString();
    }

    private static boolean isJavaExecutable(String executable) {
        String normalized = executable.toLowerCase(java.util.Locale.ROOT);
        return normalized.endsWith("java") || normalized.endsWith("java.exe");
    }

    private static ProcessIdentity identifyFromWindowsCommandLine(ProcessHandle process, Path directory, String nonce,
                                                                  long ownerPid, long ownerStartedAt,
                                                                  String executable) {
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
            return ProcessIdentity.UNKNOWN;
        }
        var startedAt = process.info().startInstant().map(Instant::toEpochMilli).orElse(Long.MIN_VALUE);
        if (startedAt == Long.MIN_VALUE) return ProcessIdentity.UNKNOWN;
        String root = System.getenv("SystemRoot");
        Path powershell = Path.of(root == null || root.isBlank() ? "C:\\Windows" : root,
                "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        if (!Files.isRegularFile(powershell)) return ProcessIdentity.UNKNOWN;

        String script = "$ErrorActionPreference='Stop'; $p=Get-CimInstance -ClassName Win32_Process -Filter 'ProcessId="
                + process.pid() + "'; if($null -eq $p){exit 3}; $cmd=[Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($p.CommandLine)); "
                + "[Console]::OutputEncoding=[Text.Encoding]::UTF8; [Console]::WriteLine(\"$($p.ProcessId)|$($p.ExecutablePath)|"
                + "$(([DateTimeOffset]$p.CreationDate).ToUnixTimeMilliseconds())|$cmd\")";
        String encodedScript = java.util.Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        Process query;
        try {
            query = new ProcessBuilder(powershell.toString(), "-NoLogo", "-NoProfile", "-NonInteractive",
                    "-WindowStyle", "Hidden", "-EncodedCommand", encodedScript)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            query.getOutputStream().close();
        } catch (IOException failure) {
            return ProcessIdentity.UNKNOWN;
        }

        CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> {
            try (var input = query.getInputStream()) {
                return input.readAllBytes();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
        try {
            if (!query.waitFor(8, TimeUnit.SECONDS)) {
                query.destroyForcibly();
                query.waitFor(1, TimeUnit.SECONDS);
                output.cancel(true);
                return ProcessIdentity.UNKNOWN;
            }
            if (query.exitValue() != 0) return ProcessIdentity.UNKNOWN;
            String[] values = new String(output.get(1, TimeUnit.SECONDS), StandardCharsets.UTF_8)
                    .strip().split("\\|", 4);
            if (values.length != 4 || Long.parseLong(values[0]) != process.pid()
                    || Long.parseLong(values[2]) != startedAt) {
                return ProcessIdentity.UNKNOWN;
            }
            if (!isJavaExecutable(values[1])) return ProcessIdentity.NO_MATCH;
            if (executable != null && !values[1].equalsIgnoreCase(executable)) return ProcessIdentity.UNKNOWN;
            if (values[3].isBlank()) return ProcessIdentity.UNKNOWN;
            String commandLine = new String(java.util.Base64.getDecoder().decode(values[3]),
                    StandardCharsets.UTF_16LE);
            String[] parsed = parseWindowsCommandLine(commandLine);
            boolean matches = matchesParserArguments(parsed, directory, nonce, ownerPid, ownerStartedAt);
            return matches ? ProcessIdentity.MATCH : ProcessIdentity.NO_MATCH;
        } catch (Exception ignored) {
            query.destroyForcibly();
            output.cancel(true);
            return ProcessIdentity.UNKNOWN;
        }
    }

    private static boolean matchesParserArguments(String[] args, Path directory, String nonce,
                                                 long ownerPid, long ownerStartedAt) {
        int markerIndex = -1;
        for (int i = 0; i < args.length; i++) {
            if (!DocumentImportParserProcess.CHILD_MARKER.equals(args[i])) continue;
            if (markerIndex >= 0) return false;
            markerIndex = i;
        }
        if (markerIndex < 0) return false;
        if (args.length < markerIndex + 8
                || !nonce.equals(args[markerIndex + 1])
                || !Long.toString(ownerPid).equals(args[markerIndex + 2])
                || !Long.toString(ownerStartedAt).equals(args[markerIndex + 3])) return false;
        try {
            Path normalizedDirectory = directory.toAbsolutePath().normalize();
            Path payload = Path.of(args[markerIndex + 5]).toAbsolutePath().normalize();
            Path result = Path.of(args[markerIndex + 7]).toAbsolutePath().normalize();
            String format = args[markerIndex + 6];
            return Path.of(args[markerIndex + 4]).toAbsolutePath().normalize().equals(normalizedDirectory)
                    && payload.equals(normalizedDirectory.resolve("payload.bin"))
                    && result.equals(normalizedDirectory.resolve("parser-result.bin"))
                    && ("pdf".equals(format) || "docx".equals(format));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static String[] parseWindowsCommandLine(String commandLine) {
        List<String> arguments = new ArrayList<>();
        int index = 0;
        while (index < commandLine.length()) {
            while (index < commandLine.length() && Character.isWhitespace(commandLine.charAt(index))) index++;
            if (index >= commandLine.length()) break;
            StringBuilder argument = new StringBuilder();
            boolean quoted = false;
            while (index < commandLine.length()) {
                char current = commandLine.charAt(index);
                if (current == '\\') {
                    int start = index;
                    while (index < commandLine.length() && commandLine.charAt(index) == '\\') index++;
                    int slashes = index - start;
                    if (index < commandLine.length() && commandLine.charAt(index) == '"') {
                        argument.append("\\".repeat(slashes / 2));
                        if (slashes % 2 == 1) argument.append('"');
                        else quoted = !quoted;
                        index++;
                    } else {
                        argument.append("\\".repeat(slashes));
                    }
                    continue;
                }
                if (current == '"') {
                    quoted = !quoted;
                    index++;
                    continue;
                }
                if (Character.isWhitespace(current) && !quoted) break;
                argument.append(current);
                index++;
            }
            arguments.add(argument.toString());
            while (index < commandLine.length() && Character.isWhitespace(commandLine.charAt(index))) index++;
        }
        return arguments.toArray(String[]::new);
    }

    enum ProcessIdentity { MATCH, NO_MATCH, UNKNOWN }

    private static boolean sameStart(ProcessHandle process, long startedAt) {
        return process.info().startInstant().map(Instant::toEpochMilli).orElse(Long.MIN_VALUE) == startedAt;
    }
}
