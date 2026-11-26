package com.propertyagent.server.knowledge.domain;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性章节切分器（P018 §4.3，纯本地计算，不调用模型）。
 *
 * <p>规则与 Migration V49 的 {@code kb_split_revision_sections} 保持一致：</p>
 * <ol>
 *   <li>Markdown {@code H1/H2/H3} 标题行开启新章节，{@code headingPath} 维护祖先标题，
 *       {@code anchor} 为确定性序号锚 {@code sec-N}（同修订版唯一）；</li>
 *   <li>无标题纯文本按空行段落聚合为连续 {@code <= 800} 字符子块，
 *       不切断单个段落；</li>
 *   <li>{@code headings_json} 只记录文档顺序中的 H2 标题。</li>
 * </ol>
 */
@Component
public class SectionSplitter {

    /** 无标题文本的段落聚合上限（字符）。 */
    public static final int MAX_BLOCK_CHARS = 800;

    private static final Pattern HEADING_LINE =
            Pattern.compile("^(#{1,3})[ \\t]+(.*?)[ \\t]*#*[ \\t]*$");
    /** 与 V49 SQL 判定一致：标题后必须是可见非 '#' 字符。 */
    private static final Pattern HEADING_PREFIX =
            Pattern.compile("^#{1,3}[ \\t]+[^# \\t]");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n[ \\t]*\\n");

    /** 一个待落库的章节草稿（尚未分配数据库主键）。 */
    public record SectionDraft(
            int ordinal,
            String heading,
            List<String> headingPath,
            String anchor,
            String content,
            int charCount,
            String contentHash) {
    }

    /** 切分结果：章节草稿与 H2 标题列表。 */
    public record SplitResult(List<SectionDraft> sections, List<String> h2Headings) {
    }

    public SplitResult split(String contentMd) {
        String content = normalizeLineEndings(contentMd == null ? "" : contentMd);
        List<String> lines = List.of(content.split("\\n", -1));
        boolean headingMode = lines.stream().anyMatch(SectionSplitter::isHeading);

        if (!headingMode) {
            List<SectionDraft> sections = splitPlainText(content);
            return new SplitResult(sections, List.of());
        }
        return splitHeadings(lines);
    }

    // ---------- 无标题：段落聚合 ----------

    private List<SectionDraft> splitPlainText(String content) {
        List<SectionDraft> sections = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        for (String paragraph : BLANK_LINES.split(content)) {
            String trimmed = paragraph.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (buffer.isEmpty()) {
                buffer.append(trimmed);
            } else if (buffer.length() + 2 + trimmed.length() <= MAX_BLOCK_CHARS) {
                buffer.append("\n\n").append(trimmed);
            } else {
                addPlainSection(sections, buffer.toString());
                buffer.setLength(0);
                buffer.append(trimmed);
            }
        }
        if (!buffer.isEmpty()) {
            addPlainSection(sections, buffer.toString());
        }
        return sections;
    }

    private void addPlainSection(List<SectionDraft> sections, String text) {
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return;
        }
        sections.add(section(sections.size() + 1, null, List.of(), trimmed));
    }

    // ---------- 标题：H1/H2/H3 切分 ----------

    private SplitResult splitHeadings(List<String> lines) {
        List<SectionDraft> sections = new ArrayList<>();
        List<String> h2Headings = new ArrayList<>();
        List<Integer> levelStack = new ArrayList<>();
        List<String> textStack = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        String currentHeading = null;
        List<String> currentPath = List.of();
        boolean open = false;

        for (String line : lines) {
            if (isHeading(line)) {
                if (open) {
                    addHeadingSection(sections, currentHeading, currentPath, body.toString());
                }
                body.setLength(0);

                Matcher matcher = HEADING_LINE.matcher(line);
                if (!matcher.matches()) {
                    continue;
                }
                int level = matcher.group(1).length();
                String title = matcher.group(2).strip();
                if (level == 2) {
                    h2Headings.add(title);
                }
                while (!levelStack.isEmpty() && levelStack.get(levelStack.size() - 1) >= level) {
                    levelStack.remove(levelStack.size() - 1);
                    textStack.remove(textStack.size() - 1);
                }
                levelStack.add(level);
                textStack.add(title);

                currentHeading = title;
                currentPath = List.copyOf(textStack);
                open = true;
                body.append(line);
            } else if (open) {
                body.append('\n').append(line);
            } else if (!line.isBlank()) {
                // 首个标题前的导言：作为无标题章节开启。
                currentHeading = null;
                currentPath = List.of();
                open = true;
                body.append(line);
            }
        }
        if (open) {
            addHeadingSection(sections, currentHeading, currentPath, body.toString());
        }
        return new SplitResult(sections, List.copyOf(h2Headings));
    }

    private void addHeadingSection(List<SectionDraft> sections, String heading,
                                   List<String> headingPath, String body) {
        String text = body.strip();
        if (text.isEmpty()) {
            return;
        }
        sections.add(section(sections.size() + 1, heading, headingPath, text));
    }

    private SectionDraft section(int ordinal, String heading, List<String> headingPath, String content) {
        return new SectionDraft(ordinal, heading, headingPath, "sec-" + ordinal, content,
                content.codePointCount(0, content.length()), sha256Hex(content));
    }

    // ---------- 公共辅助 ----------

    static boolean isHeading(String line) {
        return HEADING_PREFIX.matcher(line).lookingAt();
    }

    static String normalizeLineEndings(String value) {
        return value.replace("\r\n", "\n").replace('\r', '\n');
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
