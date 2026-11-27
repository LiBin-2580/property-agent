package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeSectionDraft;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P018 Phase 2 Q3（TEST-KB-009）：Java SectionSplitterService 与 Web sectionSplitter.ts
 * 共享 Golden Fixture 一致性校验。
 */
class SectionSplitterGoldenParityTest {

    private final SectionSplitterService splitter = new SectionSplitterService();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void javaSectionSplitterMatchesSharedGoldenFixture() throws Exception {
        Path fixture = locateFixture();
        JsonNode cases = json.readTree(Files.readString(fixture));
        assertTrue(cases.isArray() && cases.size() >= 5);

        for (JsonNode testCase : cases) {
            String name = testCase.get("name").asText();
            SectionSplitterService.SplitResult result = splitter.split(testCase.get("contentMd").asText());

            List<String> expectedH2 = new ArrayList<>();
            testCase.get("expectedH2Headings").forEach(node -> expectedH2.add(node.asText()));
            assertEquals(expectedH2, result.h2Headings(), "H2 列表不匹配: " + name);

            JsonNode expectedSections = testCase.get("expectedSections");
            assertEquals(expectedSections.size(), result.sections().size(), "章节数不匹配: " + name);
            for (int i = 0; i < expectedSections.size(); i++) {
                JsonNode exp = expectedSections.get(i);
                KnowledgeSectionDraft actual = result.sections().get(i);
                assertEquals(exp.get("ordinal").asInt(), actual.ordinal(), name + "#" + i);
                assertEquals(exp.get("anchor").asText(), actual.anchor(), name + "#" + i);
                String expHeading = exp.get("heading").isNull() ? null : exp.get("heading").asText();
                assertEquals(expHeading, actual.heading(), name + "#" + i);
                List<String> expPath = new ArrayList<>();
                exp.get("headingPath").forEach(node -> expPath.add(node.asText()));
                assertEquals(expPath, actual.headingPath(), name + "#" + i);
                assertEquals(exp.get("content").asText(), actual.content(), name + "#" + i);
            }
        }
    }

    private static Path locateFixture() {
        Path fromServer = Path.of("../../tests/fixtures/knowledge-section-splitter-golden.json").normalize();
        if (Files.exists(fromServer)) {
            return fromServer;
        }
        Path fromRoot = Path.of("tests/fixtures/knowledge-section-splitter-golden.json").normalize();
        if (Files.exists(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("找不到共享 Golden Fixture");
    }
}
