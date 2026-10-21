package com.propertyagent.server.knowledge.application;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;

/** Linux process identity token backed by the kernel boot id and /proc start ticks. */
final class DocumentImportProcessIdentity {

    static final String V1_HEADER = "property-agent-document-import-parser-v1";
    static final String V2_HEADER = "property-agent-document-import-parser-v2";

    private static final int MAX_BOOT_ID_BYTES = 64;
    private static final int MAX_STAT_BYTES = 32 * 1024;
    private static final int START_TICKS_FIELD_AFTER_COMM = 19;
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern NON_NEGATIVE_DECIMAL = Pattern.compile("(?:0|[1-9][0-9]*)");

    private DocumentImportProcessIdentity() { }

    record Token(String bootId, long startTicks) {
        String encode() {
            return bootId + ":" + startTicks;
        }
    }

    static Optional<Token> read(long expectedPid) {
        if (expectedPid <= 0 || !isLinux()) return Optional.empty();
        try {
            Optional<String> bootIdText = readAscii(Path.of("/proc/sys/kernel/random/boot_id"), MAX_BOOT_ID_BYTES);
            if (bootIdText.isEmpty() || !isCanonicalUuid(bootIdText.get())) return Optional.empty();
            Path statPath = Path.of("/proc", Long.toString(expectedPid), "stat");
            Optional<String> stat = readLatin1(statPath, MAX_STAT_BYTES);
            if (stat.isEmpty()) return Optional.empty();
            OptionalLong startTicks = parseStartTicks(expectedPid, stat.get());
            return startTicks.isPresent()
                    ? Optional.of(new Token(bootIdText.get(), startTicks.getAsLong()))
                    : Optional.empty();
        } catch (IOException | RuntimeException failure) {
            return Optional.empty();
        }
    }

    static Optional<Token> parseToken(String encoded) {
        if (encoded == null) return Optional.empty();
        int separator = encoded.indexOf(':');
        if (separator <= 0 || separator != encoded.lastIndexOf(':')) return Optional.empty();
        String bootId = encoded.substring(0, separator);
        String ticksText = encoded.substring(separator + 1);
        if (!isCanonicalUuid(bootId)) return Optional.empty();
        OptionalLong ticks = parseNonNegativeDecimal(ticksText);
        return ticks.isPresent() ? Optional.of(new Token(bootId, ticks.getAsLong())) : Optional.empty();
    }

    static OptionalLong parseStartTicks(long expectedPid, String stat) {
        if (expectedPid <= 0 || stat == null || stat.length() > MAX_STAT_BYTES) return OptionalLong.empty();
        int commandStart = stat.indexOf('(');
        int commandEnd = stat.lastIndexOf(')');
        if (commandStart <= 0 || commandEnd <= commandStart) return OptionalLong.empty();
        OptionalLong parsedPid = parseNonNegativeDecimal(stat.substring(0, commandStart).strip());
        if (parsedPid.isEmpty() || parsedPid.getAsLong() != expectedPid) return OptionalLong.empty();
        String[] fields = stat.substring(commandEnd + 1).strip().split("\\s+");
        if (fields.length <= START_TICKS_FIELD_AFTER_COMM) return OptionalLong.empty();
        return parseNonNegativeDecimal(fields[START_TICKS_FIELD_AFTER_COMM]);
    }

    static void writeParserIdentity(Path directory, long pid, long startedAt, String nonce) throws IOException {
        List<String> lines = read(pid)
                .<List<String>>map(token -> List.of(V2_HEADER, Long.toString(pid), Long.toString(startedAt),
                        nonce, token.encode()))
                .orElseGet(() -> List.of(V1_HEADER, Long.toString(pid), Long.toString(startedAt), nonce));
        Path temporary = directory.resolve("parser.identity.tmp");
        Path identity = directory.resolve("parser.identity");
        Files.writeString(temporary, String.join("\n", lines) + "\n", StandardCharsets.US_ASCII);
        try {
            Files.move(temporary, identity, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temporary, identity, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static boolean isCanonicalUuid(String value) {
        if (value == null || !CANONICAL_UUID.matcher(value).matches()) return false;
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }

    static OptionalLong parseNonNegativeDecimal(String value) {
        if (value == null || !NON_NEGATIVE_DECIMAL.matcher(value).matches()) return OptionalLong.empty();
        try {
            return OptionalLong.of(Long.parseLong(value));
        } catch (NumberFormatException failure) {
            return OptionalLong.empty();
        }
    }

    private static Optional<String> readAscii(Path path, int limit) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            byte[] contents = input.readNBytes(limit + 1);
            if (contents.length == 0 || contents.length > limit) return Optional.empty();
            for (byte value : contents) {
                if ((value & 0x80) != 0) return Optional.empty();
            }
            return Optional.of(new String(contents, StandardCharsets.US_ASCII).strip());
        }
    }

    private static Optional<String> readLatin1(Path path, int limit) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            byte[] contents = input.readNBytes(limit + 1);
            if (contents.length == 0 || contents.length > limit) return Optional.empty();
            return Optional.of(new String(contents, StandardCharsets.ISO_8859_1));
        }
    }

    static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux");
    }
}
