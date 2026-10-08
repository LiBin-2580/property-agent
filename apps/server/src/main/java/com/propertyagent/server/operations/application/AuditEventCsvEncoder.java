package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.domain.AuditEvent;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 仅编码 BR-032 白名单列，不把审计实体直接序列化到文件。 */
@Component
public class AuditEventCsvEncoder {

    private static final List<String> HEADERS = List.of(
            "id", "occurredAt", "businessDomain", "actorType", "action", "riskLevel",
            "objectType", "objectId", "fromState", "toState", "result", "correlationId");

    public byte[] encode(List<AuditEvent> events) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        appendRow(csv, HEADERS);
        for (AuditEvent event : events) {
            appendRow(csv, List.of(
                    value(event.getId()),
                    value(event.getOccurredAt()),
                    value(event.getBusinessDomain()),
                    value(event.getActorType()),
                    value(event.getAction()),
                    value(event.getRiskLevel()),
                    value(event.getObjectType()),
                    value(event.getObjectId()),
                    value(event.getFromState()),
                    value(event.getToState()),
                    value(event.getResult()),
                    value(event.getCorrelationId())));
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
