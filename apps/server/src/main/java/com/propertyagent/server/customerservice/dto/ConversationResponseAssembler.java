package com.propertyagent.server.customerservice.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.domain.Message;
import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 对话响应组装器（契约字段对齐，P004-M3-2 步骤 4 操作 8）。
 *
 * <p>P018 §5.2：Agent 回复引用拆分为管理端 {@link #staffMessage} 与业主端
 * {@link #ownerMessage} 两种投影，业主端强制裁剪内部 {@code versionId/sectionId}；
 * 来源 JSON 解析只保留一份实现，供消息写入回执与读取响应共用。</p>
 */
public final class ConversationResponseAssembler {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ConversationResponseAssembler() {
    }

    /** 管理端消息投影：保留完整引用追溯字段（versionId/sectionId/anchor/headingPath）。 */
    public static MessageResponse staffMessage(Message m) {
        return new MessageResponse(m.getId(), m.getConversationId(), m.getSenderType(),
                m.getSenderName(), m.getChannel(), m.getContent(),
                List.of(), List.of(), m.getCreatedAt(),
                m.getReplyKind(),
                parseFollowUpQuestions(m.getFollowUpQuestions()),
                parseSources(m.getSources()));
    }

    /** 业主端消息投影：强制裁剪内部 {@code versionId/sectionId}，其余引用字段保持可用。 */
    public static MessageResponse ownerMessage(Message m) {
        return ownerMessage(staffMessage(m));
    }

    /** 业主端投影（对象级）：用于写入回执等已组装响应，避免绕过裁剪。 */
    public static MessageResponse ownerMessage(MessageResponse message) {
        if (message == null) {
            return null;
        }
        List<MessageResponse.AgentReplySource> sources = message.sources() == null
                ? null
                : message.sources().stream()
                        .map(source -> new MessageResponse.AgentReplySource(
                                source.reference(), source.title(), source.snippet(),
                                null, null, source.anchor(), source.headingPath()))
                        .toList();
        return new MessageResponse(message.id(), message.conversationId(), message.senderType(),
                message.senderName(), message.channel(), message.content(),
                message.attachmentIds(), message.relatedObjectIds(), message.createdAt(),
                message.kind(), message.followUpQuestions(), sources);
    }

    /** 客服视角列表项（preview 截断 100 字符，假设 5）。 */
    public static ConversationSummaryResponse summary(UUID conversationId, String ownerName,
                                                      String unitName, Conversation conversation,
                                                      Message lastMessage, boolean agentPaused) {
        String preview = lastMessage == null ? "" : truncate(lastMessage.getContent(), 100);
        return new ConversationSummaryResponse(conversationId, ownerName, unitName,
                conversation.getStatus(), conversation.getControlState(),
                lastMessage == null ? conversation.getUpdatedAt() : lastMessage.getCreatedAt(),
                preview, agentPaused, conversation.getSource());
    }

    /** 客服视角详情（relatedObjects M3 恒空，契约字段保留；processingState M4-5 默认 RESULT）。 */
    public static ConversationDetailResponse detail(Conversation conversation, String ownerName,
                                                    String unitName, List<Message> messages,
                                                    boolean agentPaused) {
        return detail(conversation, ownerName, unitName, messages, List.of(), agentPaused);
    }

    /** 客服详情：relatedObjects 与 workOrderSources 共用同一持久来源查询结果。 */
    public static ConversationDetailResponse detail(Conversation conversation, String ownerName,
                                                    String unitName, List<Message> messages,
                                                    List<ManualWorkOrderCommands.SourceSummary> sources,
                                                    boolean agentPaused) {
        String processingState = conversation.getProcessingState();
        if (processingState == null) {
            processingState = "RESULT";
        }
        List<ConversationWorkOrderSourceSummary> workOrderSources = sources.stream()
                .map(source -> new ConversationWorkOrderSourceSummary(source.workOrderId(),
                        source.workOrderNo(), source.sourceMessageId()))
                .toList();
        return new ConversationDetailResponse(conversation.getId(), conversation.getStatus(),
                conversation.getControlState(), ownerName, unitName,
                messages.stream().map(ConversationResponseAssembler::staffMessage).toList(),
                new RelatedObjects(sources.stream().map(source -> source.workOrderId().toString()).toList(),
                        List.of(), List.of(), List.of()), workOrderSources,
                processingState, agentPaused, conversation.getSource());
    }

    /** 业主视角详情（processingState 读取列值，默认 RESULT，M3 行为不变）。 */
    public static OwnerConversationResponse owner(Conversation conversation, List<Message> messages) {
        String processingState = conversation.getProcessingState();
        if (processingState == null) {
            processingState = "RESULT";  // 默认值，M3 行为不变
        }
        return new OwnerConversationResponse(conversation.getId(), conversation.getStatus(),
                conversation.getControlState(), processingState,
                messages.stream().map(ConversationResponseAssembler::ownerMessage).toList(),
                conversation.getSource());
    }

    private static List<String> parseFollowUpQuestions(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 来源引用 JSON → 强类型投影（唯一解析实现）。
     *
     * <p>历史数据缺字段、未知字段或脏数组一律按“无引用”降级，绝不因解析失败让对话读取 500。</p>
     */
    public static List<MessageResponse.AgentReplySource> parseSources(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<Map<String, Object>> raw = OBJECT_MAPPER.readValue(json, new TypeReference<>() {});
            return raw.stream()
                    .map(ConversationResponseAssembler::toSource)
                    .toList();
        } catch (Exception ex) {
            return null;
        }
    }

    private static MessageResponse.AgentReplySource toSource(Map<String, Object> raw) {
        return new MessageResponse.AgentReplySource(
                text(raw.get("reference")),
                text(raw.get("title")),
                text(raw.get("snippet")),
                uuid(raw.get("versionId")),
                uuid(raw.get("sectionId")),
                text(raw.get("anchor")),
                stringList(raw.get("headingPath")));
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static UUID uuid(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value.toString());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> items)) {
            return null;
        }
        return items.stream().map(String::valueOf).toList();
    }

    /** 按 UTF-16 码元截断（契约无明确截断单位，采用 Java 字符串语义）。 */
    private static String truncate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text == null ? "" : text;
        }
        return text.substring(0, max);
    }
}
