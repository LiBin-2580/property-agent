package com.propertyagent.server.knowledge.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentImportParserProcessTest {

    @Test
    void missingProcessHandleExecutableUsesWindowsIdentityFallbackOrRemainsUnknown(@TempDir Path tempRoot)
            throws Exception {
        Path directory = Files.createDirectories(tempRoot.resolve("imports/document-import-unknown-executable"));
        String nonce = java.util.UUID.randomUUID().toString();
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                        ? "java.exe" : "java").toString(), "-cp", classPath,
                DocumentImportRecoverySleeper.class.getName(), nonce, "not-a-parser-marker", "unused",
                directory.toString())
                .directory(directory.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (!Files.isRegularFile(directory.resolve("parser.identity"))
                    && System.nanoTime() < deadline) Thread.sleep(20);
            assertTrue(Files.isRegularFile(directory.resolve("parser.identity")));

            ProcessHandle actual = ProcessHandle.of(child.pid()).orElseThrow();
            ProcessHandle hiddenCommand = hideCommandAndArguments(actual);
            var identity = DocumentImportTempRecoveryService.identify(hiddenCommand, directory, nonce,
                    Long.MAX_VALUE - 102, 125);
            if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
                assertTrue(identity == DocumentImportTempRecoveryService.ProcessIdentity.NO_MATCH
                                || identity == DocumentImportTempRecoveryService.ProcessIdentity.UNKNOWN,
                        "CIM may prove this is not the parser, or remain unknown; missing JVM metadata is never a match");
            } else {
                assertEquals(DocumentImportTempRecoveryService.ProcessIdentity.UNKNOWN, identity,
                        "无法查询进程命令行的平台必须保留未知身份，不能认定为不匹配");
            }
        } finally {
            child.destroyForcibly();
            child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    void timeoutForceTerminatesChildAndCleansPrivateFiles(@TempDir Path tempRoot) {
        DocumentImportTempFileService files = new DocumentImportTempFileService(tempRoot.resolve("imports").toString());
        byte[] signedPdf = "%PDF-1.7\ninvalid for parser".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        Path receivedDirectory;
        try (DocumentImportTempFile temp = files.receive(new MockMultipartFile(
                "file", "private-original-name.pdf", "application/pdf", signedPdf))) {
            receivedDirectory = temp.directory();
            DocumentImportProcessingException failure = assertThrows(DocumentImportProcessingException.class,
                    () -> new DocumentImportParserProcess(1).parse(temp));
            assertEquals("PARSE_TIMEOUT", failure.code());
        }
        assertFalse(Files.exists(receivedDirectory), "确认子进程退出后必须清理专用临时目录");
    }

    @Test
    void startupRecoveryKillsOnlyParserWithMatchingPrivateIdentity(@TempDir Path tempRoot) throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-recovery-test"));
        String nonce = java.util.UUID.randomUUID().toString();
        long orphanPid = Long.MAX_VALUE - 100;
        long orphanStartedAt = 123;
        Files.writeString(directory.resolve("owner.marker"), "property-agent-document-import-v1\n"
                + orphanPid + "\n" + orphanStartedAt + "\n" + nonce + "\n");
        Path payload = Files.createFile(directory.resolve("payload.bin"));
        Path result = directory.resolve("parser-result.bin");
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                        ? "java.exe" : "java").toString(), "-cp", classPath,
                DocumentImportRecoverySleeper.class.getName(), DocumentImportParserProcess.CHILD_MARKER,
                nonce, Long.toString(orphanPid), Long.toString(orphanStartedAt), directory.toString(),
                payload.toString(), "pdf", result.toString())
                .directory(directory.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            ProcessHandle childHandle = ProcessHandle.of(child.pid()).orElseThrow();
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (childHandle.info().arguments().isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            long identityDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (!Files.isRegularFile(directory.resolve("parser.identity"))
                    && System.nanoTime() < identityDeadline) Thread.sleep(20);
            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertEquals(true, child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(Files.exists(directory));
        } finally {
            child.destroyForcibly();
            child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    void startupRecoveryPreservesJavaProcessWithoutDedicatedParserIdentity(@TempDir Path tempRoot) throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-unrelated-java"));
        String nonce = java.util.UUID.randomUUID().toString();
        long orphanPid = Long.MAX_VALUE - 101;
        long orphanStartedAt = 124;
        Files.writeString(directory.resolve("owner.marker"), "property-agent-document-import-v1\n"
                + orphanPid + "\n" + orphanStartedAt + "\n" + nonce + "\n");
        Files.createFile(directory.resolve("payload.bin"));
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                        ? "java.exe" : "java").toString(), "-cp", classPath,
                DocumentImportRecoverySleeper.class.getName(), nonce, "not-the-child-marker", "unused",
                directory.toString())
                .directory(directory.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            ProcessHandle childHandle = ProcessHandle.of(child.pid()).orElseThrow();
            long identityDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (!Files.isRegularFile(directory.resolve("parser.identity"))
                    && System.nanoTime() < identityDeadline) Thread.sleep(20);
            assertTrue(Files.isRegularFile(directory.resolve("parser.identity")));

            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertTrue(childHandle.isAlive(), "缺少专用解析标记的 Java 进程必须保留");
            assertTrue(Files.isDirectory(directory), "无法确认身份时必须保留恢复材料");
        } finally {
            child.destroyForcibly();
            child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private static ProcessHandle hideCommandAndArguments(ProcessHandle delegate) {
        ProcessHandle.Info actualInfo = delegate.info();
        ProcessHandle.Info hiddenInfo = (ProcessHandle.Info) Proxy.newProxyInstance(
                ProcessHandle.Info.class.getClassLoader(), new Class<?>[]{ProcessHandle.Info.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "command", "arguments", "commandLine" -> Optional.empty();
                    default -> invoke(method, actualInfo, args);
                });
        return (ProcessHandle) Proxy.newProxyInstance(ProcessHandle.class.getClassLoader(),
                new Class<?>[]{ProcessHandle.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "pid" -> delegate.pid();
                    case "info" -> hiddenInfo;
                    default -> invoke(method, delegate, args);
                });
    }

    private static Object invoke(java.lang.reflect.Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
