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
 */
public final class ConversationResponseAssembler {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ConversationResponseAssembler() {
    }

    /** 消息响应（attachmentIds/relatedObjectIds M3 恒空数组，M4+ 接线；kind/followUpQuestions/sources V13_1）。 */
    public static MessageResponse message(Message m) {
        return new MessageResponse(m.getId(), m.getConversationId(), m.getSenderType(),
                m.getSenderName(), m.getChannel(), m.getContent(),
                List.of(), List.of(), m.getCreatedAt(),
                m.getReplyKind(),
                parseFollowUpQuestions(m.getFollowUpQuestions()),
                parseSources(m.getSources()));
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
                messages.stream().map(ConversationResponseAssembler::message).toList(),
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
                messages.stream().map(ConversationResponseAssembler::message).toList(),
                conversation.getSource());
    }

    @SuppressWarnings("unchecked")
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

    @SuppressWarnings("unchecked")
    private static List<MessageResponse.AgentReplySource> parseSources(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<Map<String, String>> raw = OBJECT_MAPPER.readValue(json, new TypeReference<>() {});
            return raw.stream()
                    .map(m -> new MessageResponse.AgentReplySource(
                            m.get("reference"), m.get("title"), m.get("snippet")))
                    .toList();
        } catch (Exception ex) {
            return null;
        }
    }

    /** 按 UTF-16 码元截断（契约无明确截断单位，采用 Java 字符串语义）。 */
    private static String truncate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text == null ? "" : text;
        }
        return text.substring(0, max);
    }
}
