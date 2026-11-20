package com.propertyagent.server.agentbridge.modelsetting;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class AssistantModelCatalogTest {
    @Test
    void defaultMetadataIsOptionalAndCapabilitiesDependOnPurpose() throws IOException {
        var file = temp.resolve("optional.json");
        Files.writeString(
                file,
                """
                {"models":[{"modelId":"deepseek-flash","displayName":"Flash","state":"ACTIVE",
                  "supportsTools":false,"maxOutputTokens":16}]}
                """);
        var catalog = new AssistantModelCatalog(file.toString());
        assertTrue(catalog.available());
        assertTrue(catalog.allowsNewDiagnostic("deepseek-flash"));
        assertFalse(catalog.admissible("deepseek-flash"));
        assertFalse(catalog.permitsExisting("deepseek-flash"));
        assertTrue(catalog.choices().isEmpty());
        Files.writeString(
                file,
                Files.readString(file).replace("{\"models\"", "{\"defaultModel\":null,\"models\""));
        assertFalse(new AssistantModelCatalog(file.toString()).available());
    }

    @TempDir Path temp;

    @Test
    void distinguishesNewAdmissionsDrainAndRevocation() throws IOException {
        var file = temp.resolve("catalog.json");
        var template = Files.readString(Path.of("src/test/resources/model-catalog-p017-test.json"));
        Files.writeString(
                file,
                template.replace(
                        "\"state\":\"ACTIVE\",\"supportsTools\":true,\"maxOutputTokens\":1024},",
                        "\"state\":\"DRAINING\",\"supportsTools\":true,\"maxOutputTokens\":1024},"));
        var catalog = new AssistantModelCatalog(file.toString());
        assertFalse(catalog.admissible("deepseek-flash"));
        assertTrue(catalog.permitsExisting("deepseek-flash"));
        assertFalse(catalog.permitsExisting("deepseek-retired"));
        Files.writeString(file, template.replace("1024", "15"));
        var tooSmall = new AssistantModelCatalog(file.toString());
        assertTrue(tooSmall.choices().isEmpty());
        assertFalse(tooSmall.permitsExisting("deepseek-flash"));
    }

    @Test
    void invalidOrPartialCatalogDisablesOnlyAssistant() throws IOException {
        var file = temp.resolve("catalog.json");
        var valid = Files.readString(Path.of("src/test/resources/model-catalog-p017-test.json"));
        for (String malformed :
                java.util.List.of(
                        "null",
                        "{\"defaultModel\":\"deepseek-flash\",\"models\":[null]}",
                        valid.replace("true", "\"true\""),
                        valid.replace("1024", "0"),
                        valid.replace("deepseek-fixture", "deepseek-flash"),
                        valid.replace("\"state\":", "\"extra\":1,\"state\":"),
                        valid.replace("\"state\":", "\"state\":\"REVOKED\",\"state\":"))) {
            Files.writeString(file, malformed);
            var catalog = new AssistantModelCatalog(file.toString());
            assertTrue(catalog.choices().isEmpty());
            assertFalse(catalog.admissible("deepseek-flash"));
            assertFalse(catalog.permitsExisting("deepseek-flash"));
        }
    }

    @Test
    void missingDirectoryAndInvalidPathDoNotFallBackToPackagedCatalog() throws IOException {
        for (String path :
                java.util.List.of(
                        temp.resolve("missing/catalog.json").toString(),
                        "bad" + (char) 0 + "path")) {
            var catalog = new AssistantModelCatalog(path);
            assertTrue(catalog.choices().isEmpty());
            assertFalse(catalog.permitsExisting("deepseek-flash"));
        }
    }
}
