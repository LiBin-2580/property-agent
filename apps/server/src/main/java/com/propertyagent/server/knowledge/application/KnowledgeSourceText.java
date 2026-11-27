package com.propertyagent.server.knowledge.application;

/**
 * V30 来源纯文本的安全边界（P018 V49 CHECK：{@code extracted_text <= 100000} 字符）。
 *
 * <p>PDF 解析器本身限制 100,000 个码点；DOCX 保持 AC-049 的既有输入契约，
 * 因此仅对落库的 {@code extracted_text} 做确定性截断，知识页正文仍保留完整文本。</p>
 */
final class KnowledgeSourceText {

    static final int MAX_EXTRACTED_TEXT_CODE_POINTS = 100_000;

    private KnowledgeSourceText() {
    }

    static String bound(String text) {
        if (text == null) {
            return null;
        }
        if (text.codePointCount(0, text.length()) <= MAX_EXTRACTED_TEXT_CODE_POINTS) {
            return text;
        }
        int end = text.offsetByCodePoints(0, MAX_EXTRACTED_TEXT_CODE_POINTS);
        return text.substring(0, end);
    }

    static int charCount(String text) {
        return text == null ? 0 : text.codePointCount(0, text.length());
    }
}
