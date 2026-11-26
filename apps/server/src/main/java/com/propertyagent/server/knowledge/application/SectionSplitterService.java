package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeSectionDraft;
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
public class SectionSplitterService {

    /** 无标题文本的段落聚合上限（字符）。 */
    public static final int MAX_BLOCK_CHARS = 800;
    /** 章节标题上限，与 `knowledge_section.heading VARCHAR(300)` 对齐。 */
    public static final int MAX_HEADING_CHARS = 300;

    private static final Pattern HEADING_LINE =
            Pattern.compile("^(#{1,3})[ \\t]+(.*?)[ \\t]*#*[ \\t]*$");
    /** 与 V49 SQL 判定一致：标题后必须是可见非 '#' 字符。 */
    private static final Pattern HEADING_PREFIX =
            Pattern.compile("^#{1,3}[ \\t]+[^# \\t]");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n[ \\t]*\\n");

    /** 切分结果：章节草稿与 H2 标题列表。 */
    public record SplitResult(List<KnowledgeSectionDraft> sections, List<String> h2Headings) {
    }

    public SplitResult split(String contentMd) {
        String content = normalizeLineEndings(contentMd == null ? "" : contentMd);
        List<String> lines = List.of(content.split("\\n", -1));
        boolean headingMode = lines.stream().anyMatch(SectionSplitterService::isHeading);

        if (!headingMode) {
            List<KnowledgeSectionDraft> sections = splitPlainText(content);
            return new SplitResult(sections, List.of());
        }
        return splitHeadings(lines);
    }

    // ---------- 无标题：段落聚合 ----------

    private List<KnowledgeSectionDraft> splitPlainText(String content) {
        List<KnowledgeSectionDraft> sections = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        for (String paragraph : BLANK_LINES.split(content)) {
            String trimmed = paragraph.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (buffer.isEmpty()) {
                buffer.append(trimmed);
            } else if (codePoints(buffer) + 2 + codePoints(trimmed) <= MAX_BLOCK_CHARS) {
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

    private void addPlainSection(List<KnowledgeSectionDraft> sections, String text) {
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return;
        }
        sections.add(section(sections.size() + 1, null, List.of(), trimmed));
    }

    // ---------- 标题：H1/H2/H3 切分 ----------

    private SplitResult splitHeadings(List<String> lines) {
        List<KnowledgeSectionDraft> sections = new ArrayList<>();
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
                String title = truncateCodePoints(matcher.group(2).strip(), MAX_HEADING_CHARS);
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

    private void addHeadingSection(List<KnowledgeSectionDraft> sections, String heading,
                                   List<String> headingPath, String body) {
        String text = body.strip();
        if (text.isEmpty()) {
            return;
        }
        sections.add(section(sections.size() + 1, heading, headingPath, text));
    }

    private KnowledgeSectionDraft section(int ordinal, String heading, List<String> headingPath, String content) {
        return new KnowledgeSectionDraft(ordinal, heading, headingPath, "sec-" + ordinal, content,
                content.codePointCount(0, content.length()), sha256Hex(content));
    }

    // ---------- 公共辅助 ----------

    static boolean isHeading(String line) {
        return HEADING_PREFIX.matcher(line).lookingAt();
    }

    private static int codePoints(CharSequence value) {
        return Character.codePointCount(value, 0, value.length());
    }

    static String truncateCodePoints(String value, int maxCodePoints) {
        if (value == null || codePoints(value) <= maxCodePoints) {
            return value;
        }
        int end = value.offsetByCodePoints(0, maxCodePoints);
        return value.substring(0, end);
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
