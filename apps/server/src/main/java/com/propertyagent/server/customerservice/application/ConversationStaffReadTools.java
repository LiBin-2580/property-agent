package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class ConversationStaffReadTools implements StaffReadToolSource {
    private static final String STATUS = "会话状态 OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED";
    private static final String CONTROL_STATE = "接管状态 AGENT_ACTIVE/HUMAN_TAKEOVER";
    private static final List<Tool> TOOLS = List.of(
            new Tool("conversations", "按状态、接管状态或关键词查找客服会话", SERVICE_STAFF,
                    Map.of("status", STATUS, "controlState", CONTROL_STATE, "keyword", "会话搜索关键词")),
            new Tool("conversation_detail", "查看指定客服会话的状态和关联对象统计", SERVICE_STAFF,
                    Map.of("conversationId", "必填，客服会话 UUID")),
            new Tool("conversation_statistics", "统计客服会话量、已解决、未答复和人工接管数量", SERVICE_STAFF,
                    Map.of("statDate", "统计日期 YYYY-MM-DD", "status", STATUS,
                            "controlState", CONTROL_STATE, "keyword", "会话搜索关键词"))
    );

    private final ConversationApplicationService conversations;

    ConversationStaffReadTools(ConversationApplicationService conversations) {
        this.conversations = conversations;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        if ("conversation_detail".equals(tool)) {
            var item = conversations.getConversation(uuid(filters, "conversationId", true));
            return List.of(table("客服会话详情", "admin-conversation-detail",
                    columns("unit", "房屋", "status", "状态", "control", "接管状态", "processing", "处理状态",
                            "messages", "消息条数", "workOrders", "关联工单数"),
                    List.of(row(item.id(), "unit", item.unitName(), "status", item.status(), "control", item.controlState(),
                            "processing", item.processingState(), "messages", item.messages().size(),
                            "workOrders", item.relatedObjects().workOrderIds().size()))));
        }
        var status = string(filters, "status");
        var control = string(filters, "controlState");
        var keyword = string(filters, "keyword");
        if ("conversation_statistics".equals(tool)) {
            var stats = conversations.getConversationStatistics(date(filters, "statDate"), status, control, keyword);
            return List.of(table("客服会话统计", "admin-conversations",
                    columns("date", "统计日期", "total", "总数", "open", "进行中", "resolved", "已解决",
                            "unanswered", "未答复", "takeover", "人工接管", "median", "首响中位秒数"),
                    List.of(row(null, "date", stats.statDate(), "total", stats.totalCount(), "open", stats.openCount(),
                            "resolved", stats.resolvedCount(), "unanswered", stats.unansweredCount(),
                            "takeover", stats.humanTakeoverCount(), "median", stats.firstResponseMedianSeconds()))));
        }
        var result = conversations.listConversations(status, control, keyword, offset(page), LIMIT);
        return List.of(page("客服会话", "admin-conversation-detail", columns("unit", "房屋", "status", "状态",
                        "control", "接管状态", "source", "来源", "latest", "最新消息时间"),
                result.items().stream().map(item -> row(item.id(), "unit", item.unitName(), "status", item.status(),
                        "control", item.controlState(), "source", item.source(), "latest", item.lastMessageAt())).toList(),
                result.total(), page));
    }
}
