package com.propertyagent.server.agentbridge.modelsetting;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;

/**
 * These commands select one action or model. Repeated fields must be rejected before building the
 * tree.
 */
@JsonDeserialize(using = AssistantModelCommand.Reader.class)
record AssistantModelCommand(JsonNode fields) {
    static final class Reader extends ValueDeserializer<AssistantModelCommand> {
        private static final ObjectReader FIELDS =
                JsonMapper.builder()
                        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                        .build()
                        .reader();

        @Override
        public AssistantModelCommand deserialize(JsonParser input, DeserializationContext context) {
            return new AssistantModelCommand(FIELDS.readTree(input));
        }

        @Override
        public AssistantModelCommand getNullValue(DeserializationContext context) {
            return new AssistantModelCommand(NullNode.getInstance());
        }
    }
}
