package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskExportRow;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 仅编码 FR-COL-015 白名单列（28 催缴数据导出），不把任务/账单实体直接序列化到文件。
 * 编码语义与 C10 审计导出一致：UTF-8 BOM、全列双引号、引号转义、公式注入防护。
 */
@Component
public class CollectionTaskCsvEncoder {

    private static final List<String> HEADERS = List.of(
            "taskId", "billNo", "feeType", "unitName", "ownerName", "ownerPhone",
            "taskStatus", "taskSource", "pausedReason", "currentStage",
            "unpaidAmount", "billDueDate",
            "reminderSentCount", "reminderFailedCount", "reminderRetryCount",
            "reminderSkippedCount", "reminderPendingCount", "taskCreatedAt");

    public byte[] encode(List<CollectionTaskExportRow> rows) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        appendRow(csv, HEADERS);
        for (CollectionTaskExportRow row : rows) {
            appendRow(csv, List.of(
                    value(row.id()),
                    value(row.billNo()),
                    value(row.feeType()),
                    value(row.unitName()),
                    value(row.ownerName()),
                    value(row.ownerPhone()),
                    value(row.status()),
                    value(row.source()),
                    value(row.pausedReason()),
                    value(row.currentStage()),
                    value(row.unpaidAmount()),
                    value(row.billDueDate()),
                    value(row.reminderSentCount()),
                    value(row.reminderFailedCount()),
                    value(row.reminderRetryCount()),
                    value(row.reminderSkippedCount()),
                    value(row.reminderPendingCount()),
                    value(row.createdAt())));
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }

    private static void appendRow(StringBuilder csv, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) csv.append(',');
            String safe = formulaSafe(values.get(i));
            csv.append('"').append(safe.replace("\"", "\"\"")).append('"');
        }
        csv.append("\r\n");
    }

    private static String formulaSafe(String value) {
        int first = 0;
        while (first < value.length()) {
            char ch = value.charAt(first);
            if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                first++;
            } else {
                break;
            }
        }
        if (first < value.length()) {
            char ch = value.charAt(first);
            if (ch == '=' || ch == '+' || ch == '-' || ch == '@') {
                return "'" + value;
            }
        }
        return value;
    }
}
