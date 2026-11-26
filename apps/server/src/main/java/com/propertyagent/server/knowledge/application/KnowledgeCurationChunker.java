package com.propertyagent.server.knowledge.application;

import java.util.ArrayList;
import java.util.List;

/**
 * 策展来源确定性分块（P018 §6.2）：目标 8,000～12,000 字/块，优先在段落、
 * 换行或中文句末切分；无自然边界时按码点硬切，保证不拆断代理对。
 */
public final class KnowledgeCurationChunker {

    public static final int MIN_CHUNK_CHARS = 8_000;
    public static final int MAX_CHUNK_CHARS = 12_000;

    private static final String[] BREAKS = {"\n\n", "\n", "。", "；", ". ", "; "};

    private KnowledgeCurationChunker() {
    }

    public static List<String> chunk(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<String> chunks = new ArrayList<>();
        int length = text.length();
        int start = 0;
        while (start < length) {
            int remaining = text.codePointCount(start, length);
            if (remaining <= MAX_CHUNK_CHARS) {
                chunks.add(text.substring(start));
                break;
            }
            int maxEnd = text.offsetByCodePoints(start, MAX_CHUNK_CHARS);
            int minEnd = text.offsetByCodePoints(start, MIN_CHUNK_CHARS);
            int cut = naturalCut(text, start, minEnd, maxEnd);
            chunks.add(text.substring(start, cut));
            start = cut;
        }
        return List.copyOf(chunks);
    }

    private static int naturalCut(String text, int start, int minEnd, int maxEnd) {
        for (String boundary : BREAKS) {
            int index = text.lastIndexOf(boundary, maxEnd - boundary.length());
            if (index >= minEnd) {
                return index + boundary.length();
            }
        }
        return maxEnd;
    }
}
