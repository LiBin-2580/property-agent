package com.propertyagent.server.customerservice.dto;

import com.propertyagent.server.customerservice.domain.Message;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息来源引用强类型解析与业主端裁剪单测（P018 §5.2）。
 *
 * <p>管理端投影保留 {@code versionId/sectionId/anchor/headingPath}；业主端投影必须
 * 清空内部 {@code versionId/sectionId}，同时保留 reference/title/snippet 与
 * {@code headingPath} 数组。</p>
 */
class ConversationResponseAssemblerTest {

    private static final String SOURCES_JSON = """
            [{"reference":"knowledge:1324#sec-1","title":"停车规定","snippet":"停车正文",
              "versionId":"11111111-1111-1111-1111-aaaaaaaaaaaa",
              "sectionId":"22222222-2222-2222-2222-bbbbbbbbbbbb",
              "anchor":"sec-1","headingPath":["第一章","停车"]}]
            """;

    @Test
    void staffMessage_keepsInternalReferenceFields() {
        Message message = agentMessage();

        MessageResponse response = ConversationResponseAssembler.staffMessage(message);

        MessageResponse.AgentReplySource source = response.sources().get(0);
        assertEquals("停车规定", source.title());
        assertEquals(UUID.fromString("11111111-1111-1111-1111-aaaaaaaaaaaa"), source.versionId());
        assertEquals(UUID.fromString("22222222-2222-2222-2222-bbbbbbbbbbbb"), source.sectionId());
        assertEquals("sec-1", source.anchor());
        assertEquals(List.of("第一章", "停车"), source.headingPath());
    }

    @Test
    void ownerMessage_stripsVersionAndSectionIds() {
        MessageResponse response = ConversationResponseAssembler.ownerMessage(agentMessage());

        MessageResponse.AgentReplySource source = response.sources().get(0);
        assertEquals("knowledge:1324#sec-1", source.reference());
        assertEquals("停车正文", source.snippet());
        assertNull(source.versionId(), "业主端不得输出 versionId");
        assertNull(source.sectionId(), "业主端不得输出 sectionId");
        assertEquals("sec-1", source.anchor());
        assertEquals(List.of("第一章", "停车"), source.headingPath());
    }

    @Test
    void ownerMessage_projectionFromResponseAlsoStripsInternalIds() {
        MessageResponse staff = ConversationResponseAssembler.staffMessage(agentMessage());

        MessageResponse owner = ConversationResponseAssembler.ownerMessage(staff);

        assertNull(owner.sources().get(0).versionId());
        assertNull(owner.sources().get(0).sectionId());
    }

    @Test
    void parseSources_returnsNullForBlankOrMalformedJson() {
        assertNull(ConversationResponseAssembler.parseSources(null));
        assertNull(ConversationResponseAssembler.parseSources("  "));
        assertNull(ConversationResponseAssembler.parseSources("{not-json"));
    }

    @Test
    void parseSources_toleratesLegacyThreeFieldEntries() {
        List<MessageResponse.AgentReplySource> sources = ConversationResponseAssembler.parseSources(
                "[{\"reference\":\"knowledge:1#sec-1\",\"title\":\"旧引用\",\"snippet\":\"旧摘要\"}]");

        assertEquals(1, sources.size());
        assertEquals("旧引用", sources.get(0).title());
        assertNull(sources.get(0).versionId());
        assertNull(sources.get(0).headingPath());
    }

    @Test
    void ownerMessage_keepsNonAgentMessagesUnchanged() {
        Message message = new Message();
        message.setId(UUID.randomUUID());
        message.setConversationId(UUID.randomUUID());
        message.setSenderType(Message.SENDER_OWNER);
        message.setSenderName("王五");
        message.setChannel("OWNER_WEB");
        message.setContent("业主消息");
        message.setCreatedAt(java.time.Instant.now());

        MessageResponse response = ConversationResponseAssembler.ownerMessage(message);

        assertNull(response.sources());
        assertEquals("业主消息", response.content());
        assertTrue(response.attachmentIds().isEmpty());
    }

    private static Message agentMessage() {
        Message message = new Message();
        message.setId(UUID.randomUUID());
        message.setConversationId(UUID.randomUUID());
        message.setSenderType(Message.SENDER_AGENT);
        message.setSenderName("Agent");
        message.setChannel("AGENT");
        message.setContent("按停车规定执行");
        message.setReplyKind("ANSWER");
        message.setSources(SOURCES_JSON);
        message.setCreatedAt(java.time.Instant.now());
        return message;
    }
}
