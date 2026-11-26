package com.propertyagent.server.agentbridge.financechat;

import tools.jackson.databind.JsonNode;

final class FinanceDrilldownRequest {
    private FinanceDrilldownRequest() {}

    record Page(int offset, int limit) {}

    record Payer(String ref, Page page) {}

    static Page page(String raw) {
        var body = FinanceChatCommand.object(raw);
        if (body.size() != 2) throw FinanceChatCommand.invalid();
        return pagination(body);
    }

    static Payer payer(String raw) {
        var body = FinanceChatCommand.object(raw);
        if (body.size() != 3) throw FinanceChatCommand.invalid();
        return new Payer(ref(body, "payerGroupRef"), pagination(body));
    }

    static String choice(String raw) {
        var body = FinanceChatCommand.object(raw);
        if (body.size() != 1) throw FinanceChatCommand.invalid();
        return ref(body, "billChoiceRef");
    }

    private static String ref(JsonNode body, String field) {
        String value = FinanceChatCommand.text(body, field);
        if (value.isBlank() || value.length() > 256) throw FinanceChatCommand.invalid();
        return value;
    }

    private static Page pagination(JsonNode body) {
        var offset = body.path("offset");
        var limit = body.path("limit");
        if (!offset.isIntegralNumber()
                || !offset.canConvertToInt()
                || offset.asInt() < 0
                || !limit.isIntegralNumber()
                || !limit.canConvertToInt()
                || limit.asInt() < 1
                || limit.asInt() > 100) throw FinanceChatCommand.invalid();
        return new Page(offset.asInt(), limit.asInt());
    }
}
