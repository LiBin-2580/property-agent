package com.propertyagent.server.knowledge.application;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

class DocumentImportRecoverySafetyTest {

    @Test
    void liveOwnerWithDifferentReportedStartTimeRetainsRecoveryDirectory(@TempDir Path tempRoot)
            throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-live-owner"));
        Path payload = Files.createFile(directory.resolve("payload.bin"));
        String nonce = UUID.randomUUID().toString();
        long ownerPid = ProcessHandle.current().pid();
        long actualOwnerStart = ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli();
        long mismatchedOwnerStart = actualOwnerStart + 1_000;
        Files.writeString(directory.resolve("owner.marker"), ownerMarker(ownerPid, mismatchedOwnerStart, nonce));
        Files.writeString(directory.resolve("parser.identity"), parserIdentity(
                Long.MAX_VALUE - 200, 123, nonce));

        new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                .recoverAtStartup();

        assertTrue(Files.isDirectory(directory), "a live owner is retained when start-time comparison is ambiguous");
        assertTrue(Files.exists(payload), "recovery material remains available to the live owner");
    }

    @Test
    void liveV1ParserWithDifferentReportedStartTimeIsNotAssumedExited(@TempDir Path tempRoot) throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-live-v1-parser"));
        String nonce = UUID.randomUUID().toString();
        long ownerPid = Long.MAX_VALUE - 201;
        long ownerStartedAt = 124;
        Files.writeString(directory.resolve("owner.marker"), ownerMarker(ownerPid, ownerStartedAt, nonce));
        Process child = startParserSleeper(directory, nonce, ownerPid, ownerStartedAt);
        Path payload = directory.resolve("payload.bin");
        try {
            Path identityFile = directory.resolve("parser.identity");
            awaitFile(identityFile);
            List<String> identity = Files.readAllLines(identityFile);
            long recordedStart = Long.parseLong(identity.get(2));
            Files.write(identityFile, List.of(DocumentImportProcessIdentity.V1_HEADER, identity.get(1),
                    Long.toString(recordedStart + 1_000), nonce));

            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertTrue(child.isAlive(), "a live v1 parser with ambiguous start time must not be treated as exited");
            assertTrue(Files.isDirectory(directory), "recovery material remains while the parser is alive");
            assertTrue(Files.exists(payload));
        } finally {
            child.destroyForcibly();
            assertTrue(child.waitFor(5, TimeUnit.SECONDS), "test child exit must be confirmed before TempDir cleanup");
        }
    }

    @Test
    void linuxStatParserUsesLastClosingParenthesisAndValidatesPid() {
        List<String> fields = new java.util.ArrayList<>();
        fields.add("S");
        for (int index = 1; index < 19; index++) fields.add("0");
        fields.add("987654321");
        String stat = "4242 (java name ) with ) parens) " + String.join(" ", fields);

        assertEquals(987654321L,
                DocumentImportProcessIdentity.parseStartTicks(4242, stat).orElseThrow());
        assertTrue(DocumentImportProcessIdentity.parseStartTicks(42, stat).isEmpty());
        assertTrue(DocumentImportProcessIdentity.parseStartTicks(4242,
                stat.replace("987654321", "-1")).isEmpty());
    }

    @Test
    void nativeTokenParserRequiresCanonicalUuidAndNonNegativeCanonicalTicks() {
        String bootId = "123e4567-e89b-12d3-a456-426614174000";

        assertEquals(new DocumentImportProcessIdentity.Token(bootId, 42),
                DocumentImportProcessIdentity.parseToken(bootId + ":42").orElseThrow());
        assertTrue(DocumentImportProcessIdentity.parseToken("123e4567-e89b-12d3-a456-42661417400:42").isEmpty());
        assertTrue(DocumentImportProcessIdentity.parseToken(bootId + ":-1").isEmpty());
        assertTrue(DocumentImportProcessIdentity.parseToken(bootId + ":042").isEmpty());
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void v2NativeTokenAllowsEpochDifferenceButStillTerminatesMatchingParser(@TempDir Path tempRoot)
            throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-v2-epoch-drift"));
        String nonce = UUID.randomUUID().toString();
        long ownerPid = Long.MAX_VALUE - 202;
        long ownerStartedAt = 125;
        Files.writeString(directory.resolve("owner.marker"), ownerMarker(ownerPid, ownerStartedAt, nonce));
        Process child = startParserSleeper(directory, nonce, ownerPid, ownerStartedAt);
        try {
            Path identityFile = directory.resolve("parser.identity");
            awaitFile(identityFile);
            List<String> identity = Files.readAllLines(identityFile);
            assertEquals(DocumentImportProcessIdentity.V2_HEADER, identity.get(0));
            long recordedStart = Long.parseLong(identity.get(2));
            Files.write(identityFile, List.of(identity.get(0), identity.get(1),
                    Long.toString(recordedStart + 1_000), identity.get(3), identity.get(4)));

            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertTrue(child.waitFor(5, TimeUnit.SECONDS), "native token and argv must permit confirmed parser termination");
            assertFalse(Files.exists(directory));
        } finally {
            stopAndConfirm(child);
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void v2WrongNativeTokenPreservesLiveParser(@TempDir Path tempRoot) throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-v2-wrong-token"));
        String nonce = UUID.randomUUID().toString();
        long ownerPid = Long.MAX_VALUE - 203;
        long ownerStartedAt = 126;
        Files.writeString(directory.resolve("owner.marker"), ownerMarker(ownerPid, ownerStartedAt, nonce));
        Process child = startParserSleeper(directory, nonce, ownerPid, ownerStartedAt);
        try {
            Path identityFile = directory.resolve("parser.identity");
            awaitFile(identityFile);
            List<String> identity = Files.readAllLines(identityFile);
            DocumentImportProcessIdentity.Token token =
                    DocumentImportProcessIdentity.parseToken(identity.get(4)).orElseThrow();
            Files.write(identityFile, List.of(identity.get(0), identity.get(1), identity.get(2), identity.get(3),
                    token.bootId() + ":" + (token.startTicks() + 1)));

            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertTrue(child.isAlive());
            assertTrue(Files.exists(directory.resolve("payload.bin")));
        } finally {
            stopAndConfirm(child);
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void malformedV2TokenDoesNotFallBackToArgvEnumeration(@TempDir Path tempRoot) throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-v2-malformed-token"));
        String nonce = UUID.randomUUID().toString();
        long ownerPid = Long.MAX_VALUE - 204;
        long ownerStartedAt = 127;
        Files.writeString(directory.resolve("owner.marker"), ownerMarker(ownerPid, ownerStartedAt, nonce));
        Process child = startParserSleeper(directory, nonce, ownerPid, ownerStartedAt);
        try {
            Path identityFile = directory.resolve("parser.identity");
            awaitFile(identityFile);
            List<String> identity = Files.readAllLines(identityFile);
            assertEquals(DocumentImportProcessIdentity.V2_HEADER, identity.get(0));
            Files.write(identityFile, List.of(identity.get(0), identity.get(1), identity.get(2), identity.get(3),
                    "not-a-native-token"));

            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertTrue(child.isAlive());
            assertTrue(Files.exists(directory.resolve("payload.bin")));
        } finally {
            stopAndConfirm(child);
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void v2NativeTokenStillRequiresExactParserArguments(@TempDir Path tempRoot) throws Exception {
        Path root = tempRoot.resolve("imports");
        Path directory = Files.createDirectories(root.resolve("document-import-v2-wrong-argv"));
        String expectedNonce = UUID.randomUUID().toString();
        String childNonce = UUID.randomUUID().toString();
        long ownerPid = Long.MAX_VALUE - 205;
        long ownerStartedAt = 128;
        Files.writeString(directory.resolve("owner.marker"), ownerMarker(ownerPid, ownerStartedAt, expectedNonce));
        Process child = startParserSleeper(directory, childNonce, ownerPid, ownerStartedAt);
        try {
            Path identityFile = directory.resolve("parser.identity");
            awaitFile(identityFile);
            List<String> identity = Files.readAllLines(identityFile);
            assertEquals(DocumentImportProcessIdentity.V2_HEADER, identity.get(0));
            Files.write(identityFile, List.of(identity.get(0), identity.get(1), identity.get(2), expectedNonce,
                    identity.get(4)));

            new DocumentImportTempRecoveryService(new DocumentImportTempFileService(root.toString()))
                    .recoverAtStartup();

            assertTrue(child.isAlive());
            assertTrue(Files.exists(directory.resolve("payload.bin")));
        } finally {
            stopAndConfirm(child);
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void procFallbackReturnsUnknownWhenProcessHandleStartEpochChanges(@TempDir Path tempRoot) throws Exception {
        Path directory = Files.createDirectories(tempRoot.resolve("document-import-proc-fallback"));
        String nonce = UUID.randomUUID().toString();
        long ownerPid = Long.MAX_VALUE - 206;
        long ownerStartedAt = 129;
        Process child = startParserSleeper(directory, nonce, ownerPid, ownerStartedAt);
        try {
            awaitFile(directory.resolve("parser.identity"));
            ProcessHandle actual = ProcessHandle.of(child.pid()).orElseThrow();
            long actualStart = actual.info().startInstant().orElseThrow().toEpochMilli();
            AtomicInteger startReads = new AtomicInteger();
            ProcessHandle.Info hiddenInfo = (ProcessHandle.Info) Proxy.newProxyInstance(
                    ProcessHandle.Info.class.getClassLoader(), new Class<?>[]{ProcessHandle.Info.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "command", "arguments", "commandLine" -> Optional.empty();
                        case "startInstant" -> Optional.of(Instant.ofEpochMilli(
                                actualStart + (startReads.getAndIncrement() == 0 ? 0 : 1_000)));
                        default -> invoke(method, actual.info(), args);
                    });
            ProcessHandle hiddenHandle = (ProcessHandle) Proxy.newProxyInstance(
                    ProcessHandle.class.getClassLoader(), new Class<?>[]{ProcessHandle.class},
                    (proxy, method, args) -> method.getName().equals("info")
                            ? hiddenInfo : invoke(method, actual, args));

            assertEquals(DocumentImportTempRecoveryService.ProcessIdentity.UNKNOWN,
                    DocumentImportTempRecoveryService.identify(hiddenHandle, directory, nonce,
                            ownerPid, ownerStartedAt));
            assertTrue(child.isAlive());
        } finally {
            stopAndConfirm(child);
        }
    }

    private static String ownerMarker(long ownerPid, long ownerStartedAt, String nonce) {
        return "property-agent-document-import-v1\n" + ownerPid + "\n" + ownerStartedAt + "\n" + nonce + "\n";
    }

    private static String parserIdentity(long parserPid, long parserStartedAt, String nonce) {
        return "property-agent-document-import-parser-v1\n"
                + parserPid + "\n" + parserStartedAt + "\n" + nonce + "\n";
    }

    private static void stopAndConfirm(Process child) throws InterruptedException {
        if (child.isAlive()) child.destroyForcibly();
        assertTrue(child.waitFor(5, TimeUnit.SECONDS), "test child exit must be confirmed before TempDir cleanup");
    }

    private static Process startParserSleeper(Path directory, String nonce, long ownerPid, long ownerStartedAt)
            throws IOException {
        Path payload = Files.createFile(directory.resolve("payload.bin"));
        Path result = directory.resolve("parser-result.bin");
        String javaExecutable = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "java.exe" : "java";
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", javaExecutable).toString(),
                "-cp", classPath, DocumentImportRecoverySleeper.class.getName(),
                DocumentImportParserProcess.CHILD_MARKER, nonce, Long.toString(ownerPid),
                Long.toString(ownerStartedAt), directory.toString(), payload.toString(), "pdf", result.toString())
                .directory(directory.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    private static void awaitFile(Path file) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!Files.isRegularFile(file) && System.nanoTime() < deadline) Thread.sleep(20);
        assertTrue(Files.isRegularFile(file), "child must write its private identity before recovery");
    }

    private static Object invoke(java.lang.reflect.Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
