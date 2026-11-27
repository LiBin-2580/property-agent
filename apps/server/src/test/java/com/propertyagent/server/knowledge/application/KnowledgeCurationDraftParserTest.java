package com.propertyagent.server.knowledge.application;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KnowledgeCurationDraftParserTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID PAGE_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");

    @Test
    void parsesValidDraft() throws Exception {
        var draft = KnowledgeCurationDraftParser.parse(JSON.readTree(valid("UPDATE_PAGE", PAGE_ID)),
                Set.of(PAGE_ID));
        assertEquals("deepseek-flash", draft.modelId());
        assertEquals(1, draft.proposals().size());
        assertEquals("update-page", draft.proposals().get(0).slug());
        assertEquals("引用原文", draft.proposals().get(0).citations().get(0).quote());
    }

    @Test
    void rejectsUpdateOutsideWikiIndex() throws Exception {
        assertThrows(KnowledgeCurationDraftParser.CurationDraftException.class,
                () -> KnowledgeCurationDraftParser.parse(JSON.readTree(valid("UPDATE_PAGE",
                        UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002"))), Set.of(PAGE_ID)));
    }

    @Test
    void rejectsCreateWithTargetAndInvalidSlugAndUnknownRelation() throws Exception {
        assertThrows(KnowledgeCurationDraftParser.CurationDraftException.class,
                () -> KnowledgeCurationDraftParser.parse(JSON.readTree(valid("CREATE_PAGE", PAGE_ID)),
                        Set.of(PAGE_ID)));
        assertThrows(KnowledgeCurationDraftParser.CurationDraftException.class,
                () -> KnowledgeCurationDraftParser.parse(JSON.readTree(valid("CREATE_PAGE", null)
                        .replace("update-page", "含中文")), Set.of(PAGE_ID)));
        assertThrows(KnowledgeCurationDraftParser.CurationDraftException.class,
                () -> KnowledgeCurationDraftParser.parse(JSON.readTree(valid("CREATE_PAGE", null)
                        .replace("RELATED", "UNKNOWN")), Set.of(PAGE_ID)));
    }

    @Test
    void rejectsWrongSchemaAndOversizedProposalList() throws Exception {
        assertThrows(KnowledgeCurationDraftParser.CurationDraftException.class,
                () -> KnowledgeCurationDraftParser.parse(JSON.readTree(valid("CREATE_PAGE", null)
                        .replace("knowledge-wiki-draft-v1", "v2")), Set.of(PAGE_ID)));
        String proposals = String.join(",", java.util.Collections.nCopies(21, proposal("CREATE_PAGE", null)));
        assertThrows(KnowledgeCurationDraftParser.CurationDraftException.class,
                () -> KnowledgeCurationDraftParser.parse(JSON.readTree(
                        "{\"schemaVersion\":\"knowledge-wiki-draft-v1\",\"modelId\":\"m\","
                                + "\"promptVersion\":\"p\",\"proposals\":[" + proposals + "]}"),
                        Set.of(PAGE_ID)));
    }

    private static String valid(String action, UUID target) {
        return "{\"schemaVersion\":\"knowledge-wiki-draft-v1\",\"modelId\":\"deepseek-flash\","
                + "\"promptVersion\":\"knowledge-curator-v1\",\"proposals\":["
                + proposal(action, target) + "]}";
    }

    private static String proposal(String action, UUID target) {
        return "{\"action\":\"" + action + "\",\"targetArticleId\":"
                + (target == null ? "null" : "\"" + target + "\"")
                + ",\"slug\":\"update-page\",\"title\":\"标题\",\"summary\":\"摘要\","
                + "\"aliases\":[],\"category\":\"制度\",\"pageType\":\"POLICY\","
                + "\"suggestedAudience\":\"STAFF\",\"contentMd\":\"# 标题\\n\\n正文\","
                + "\"links\":[{\"targetArticleId\":null,\"targetSlug\":\"other-page\","
                + "\"relation\":\"RELATED\",\"label\":null}],"
                + "\"citations\":[{\"quote\":\"引用原文\",\"locator\":\"第一条\"}]}";
    }
}
