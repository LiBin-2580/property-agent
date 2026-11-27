package com.propertyagent.server.knowledge.application;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeCurationChunkerTest {

    @Test
    void shortTextStaysOneChunk() {
        assertEquals(List.of("短文本"), KnowledgeCurationChunker.chunk("短文本"));
    }

    @Test
    void longTextIsSplitWithinTargetRangeAndConcatenatesBack() {
        String text = "制度条款。".repeat(6_000);
        List<String> chunks = KnowledgeCurationChunker.chunk(text);
        assertTrue(chunks.size() > 1);
        assertEquals(text, String.join("", chunks));
        for (int index = 0; index < chunks.size(); index++) {
            int chars = chunks.get(index).codePointCount(0, chunks.get(index).length());
            assertTrue(chars <= KnowledgeCurationChunker.MAX_CHUNK_CHARS);
            if (index < chunks.size() - 1) {
                assertTrue(chars >= KnowledgeCurationChunker.MIN_CHUNK_CHARS);
            }
        }
    }

    @Test
    void prefersParagraphBoundary() {
        String first = "一".repeat(9_000) + "\n\n";
        String text = first + "二".repeat(9_000);
        List<String> chunks = KnowledgeCurationChunker.chunk(text);
        assertEquals(first, chunks.get(0));
    }

    @Test
    void boundaryAtChunkEndNeverExceedsMaxChars() {
        String text = "一".repeat(11_999) + "\n\n" + "二".repeat(9_000);
        List<String> chunks = KnowledgeCurationChunker.chunk(text);
        assertEquals(text, String.join("", chunks));
        for (String chunk : chunks) {
            assertTrue(chunk.codePointCount(0, chunk.length()) <= KnowledgeCurationChunker.MAX_CHUNK_CHARS);
        }
    }

    @Test
    void splitDoesNotBreakSurrogatePairs() {
        String text = "😀".repeat(10_000);
        List<String> chunks = KnowledgeCurationChunker.chunk(text);
        assertEquals(text, String.join("", chunks));
        for (String chunk : chunks) {
            assertTrue(chunk.codePointCount(0, chunk.length()) <= KnowledgeCurationChunker.MAX_CHUNK_CHARS);
        }
    }
}
