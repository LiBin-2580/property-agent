package com.propertyagent.server.knowledge.application;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 子进程入口。所有诊断输出由父进程丢弃，结果通过专用临时协议文件返回。 */
public final class DocumentImportParserMain {

    private static final int CODE_OK = 0;
    private static final int CODE_INVALID = 1;
    private static final int CODE_ENCRYPTED = 2;
    private static final int CODE_NO_TEXT = 3;
    private static final int CODE_LIMIT = 4;
    private static final int MAX_DOCX_ENTRIES = 1000;
    private static final long MAX_DOCX_ENTRY_BYTES = 8L * 1024 * 1024;
    private static final int MAX_DOCX_TEXT_BYTES = 8 * 1024 * 1024;
    private static final int MAX_PDF_PAGES = 200;
    private static final int MAX_PDF_CODE_POINTS = 100_000;
    private static final int MAX_PDF_TEXT_BYTES = 1024 * 1024;

    private DocumentImportParserMain() { }

    public static void main(String[] args) {
        int code = run(args);
        System.exit(code == CODE_OK ? 0 : 1);
    }

    public static int run(String[] args) {
        if (args == null || args.length != 8 || !DocumentImportParserProcess.CHILD_MARKER.equals(args[0])) {
            return 1;
        }
        Path workDirectory = Path.of(args[4]).toAbsolutePath().normalize();
        Path input = Path.of(args[5]).toAbsolutePath().normalize();
        Path output = Path.of(args[7]).toAbsolutePath().normalize();
        if (!input.startsWith(workDirectory) || !output.startsWith(workDirectory)
                || !Files.isRegularFile(input)) {
            return 1;
        }

        try {
            long parserPid = ProcessHandle.current().pid();
            long parserStartedAt = ProcessHandle.current().info().startInstant()
                    .orElseThrow(() -> new IOException("解析进程启动时间不可用")).toEpochMilli();
            Path identity = workDirectory.resolve("parser.identity");
            Path temporaryIdentity = workDirectory.resolve("parser.identity.tmp");
            Files.writeString(temporaryIdentity,
                    "property-agent-document-import-parser-v1\n" + parserPid + "\n" + parserStartedAt + "\n"
                            + args[1] + "\n", StandardCharsets.US_ASCII);
            try {
                Files.move(temporaryIdentity, identity, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporaryIdentity, identity, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException failure) {
            return 1;
        }

        int status = CODE_INVALID;
        String text = "";
        try {
            text = switch (args[6]) {
                case "pdf" -> parsePdf(input);
                case "docx" -> parseDocx(input);
                default -> throw new InvalidDocumentException();
            };
            if (text == null || text.isBlank()) {
                throw new NoTextException();
            }
            status = CODE_OK;
        } catch (EncryptedDocumentException ex) {
            status = CODE_ENCRYPTED;
        } catch (NoTextException ex) {
            status = CODE_NO_TEXT;
        } catch (ResourceLimitException ex) {
            status = CODE_LIMIT;
        } catch (Exception ex) {
            status = isZipLimitFailure(ex) ? CODE_LIMIT : CODE_INVALID;
        }

        try (DataOutputStream result = new DataOutputStream(Files.newOutputStream(output))) {
            result.writeInt(status);
            if (status == CODE_OK) {
                result.write(text.getBytes(StandardCharsets.UTF_8));
            }
            result.flush();
            return status;
        } catch (IOException ignored) {
            return 1;
        }
    }

    private static String parsePdf(Path input) throws IOException {
        validatePdfEnd(input);
        try (PDDocument document = Loader.loadPDF(input.toFile())) {
            if (document.isEncrypted()) throw new EncryptedDocumentException();
            if (document.getNumberOfPages() > MAX_PDF_PAGES) throw new ResourceLimitException();
            BoundedTextWriter writer = new BoundedTextWriter(MAX_PDF_CODE_POINTS, MAX_PDF_TEXT_BYTES);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.writeText(document, writer);
            writer.flush();
            return writer.toString();
        } catch (org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException ex) {
            throw new EncryptedDocumentException();
        }
    }

    private static void validatePdfEnd(Path input) throws IOException {
        long length = Files.size(input);
        int tailLength = (int) Math.min(length, 2048);
        byte[] tail;
        try (var channel = Files.newByteChannel(input)) {
            channel.position(Math.max(0, length - tailLength));
            java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(tailLength);
            while (buffer.hasRemaining() && channel.read(buffer) > 0) { }
            tail = buffer.array();
        }
        if (new String(tail, StandardCharsets.ISO_8859_1).lastIndexOf("%%EOF") < 0) {
            throw new InvalidDocumentException();
        }
    }

    private static String parseDocx(Path input) throws IOException {
        validateDocxPackage(input);
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(MAX_DOCX_ENTRY_BYTES);
        ZipSecureFile.setMaxTextSize(MAX_DOCX_TEXT_BYTES);

        BoundedTextBuilder text = new BoundedTextBuilder(Integer.MAX_VALUE, MAX_DOCX_TEXT_BYTES);
        try (XWPFDocument document = new XWPFDocument(Files.newInputStream(input))) {
            appendBodyElements(document.getBodyElements(), text);
        } catch (org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException ex) {
            throw new InvalidDocumentException();
        }
        return text.toString();
    }

    private static void validateDocxPackage(Path input) throws IOException {
        int entries = 0;
        Set<String> required = new HashSet<>();
        try (ZipFile zip = new ZipFile(input.toFile())) {
            Enumeration<? extends ZipEntry> all = zip.entries();
            while (all.hasMoreElements()) {
                ZipEntry entry = all.nextElement();
                if (++entries > MAX_DOCX_ENTRIES) throw new ResourceLimitException();
                if (entry.getSize() > MAX_DOCX_ENTRY_BYTES) throw new ResourceLimitException();
                if ("[Content_Types].xml".equals(entry.getName())
                        || "word/document.xml".equals(entry.getName())) {
                    required.add(entry.getName());
                }
            }
            if (!required.contains("[Content_Types].xml") || !required.contains("word/document.xml")) {
                throw new InvalidDocumentException();
            }
            ZipEntry types = zip.getEntry("[Content_Types].xml");
            try (var contentTypes = zip.getInputStream(types)) {
                byte[] metadata = contentTypes.readNBytes(1024 * 1024 + 1);
                String xml = new String(metadata, StandardCharsets.UTF_8);
                if (metadata.length > 1024 * 1024
                        || !xml.contains("application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml")) {
                    throw new InvalidDocumentException();
                }
            }
        } catch (java.util.zip.ZipException ex) {
            throw new InvalidDocumentException();
        }
    }

    private static void appendBodyElements(Iterable<IBodyElement> elements, BoundedTextBuilder text) {
        for (IBodyElement element : elements) {
            if (element instanceof XWPFParagraph paragraph) {
                text.append(paragraph.getText());
                text.append("\n");
            } else if (element instanceof XWPFTable table) {
                for (XWPFTableRow row : table.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        appendBodyElements(cell.getBodyElements(), text);
                        text.append("\t");
                    }
                    text.append("\n");
                }
            }
        }
    }

    private static boolean isZipLimitFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current.getClass().getName().contains("ZipBomb")) return true;
        }
        return false;
    }

    private static final class BoundedTextBuilder {
        private final int maxCodePoints;
        private final int maxUtf8Bytes;
        private final StringBuilder value = new StringBuilder();
        private int codePoints;
        private int bytes;

        private BoundedTextBuilder(int maxCodePoints, int maxUtf8Bytes) {
            this.maxCodePoints = maxCodePoints;
            this.maxUtf8Bytes = maxUtf8Bytes;
        }

        void append(String next) {
            if (next == null || next.isEmpty()) return;
            for (int offset = 0; offset < next.length();) {
                int cp = next.codePointAt(offset);
                int chars = Character.charCount(cp);
                int utf8 = cp <= 0x7f ? 1 : cp <= 0x7ff ? 2 : cp <= 0xffff ? 3 : 4;
                if (codePoints + 1 > maxCodePoints || bytes + utf8 > maxUtf8Bytes) {
                    throw new ResourceLimitException();
                }
                value.appendCodePoint(cp);
                codePoints++;
                bytes += utf8;
                offset += chars;
            }
        }

        @Override
        public String toString() { return value.toString(); }
    }

    private static final class BoundedTextWriter extends Writer {
        private final BoundedTextBuilder delegate;
        private BoundedTextWriter(int maxCodePoints, int maxUtf8Bytes) {
            delegate = new BoundedTextBuilder(maxCodePoints, maxUtf8Bytes);
        }
        @Override public void write(char[] chars, int offset, int length) {
            delegate.append(new String(chars, offset, length));
        }
        @Override public void write(String value, int offset, int length) {
            delegate.append(value.substring(offset, offset + length));
        }
        @Override public void flush() { }
        @Override public void close() { }
        @Override public String toString() { return delegate.toString(); }
    }

    private static class InvalidDocumentException extends RuntimeException { }
    private static class EncryptedDocumentException extends RuntimeException { }
    private static class NoTextException extends RuntimeException { }
    private static class ResourceLimitException extends RuntimeException { }
}
