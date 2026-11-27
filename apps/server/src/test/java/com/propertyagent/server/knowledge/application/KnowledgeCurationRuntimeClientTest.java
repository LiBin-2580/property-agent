package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.ServiceAuthSigner;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KnowledgeCurationRuntimeClientTest {

    private static final ServiceAuthSigner SIGNER = new ServiceAuthSigner("test-signing-key");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void signsExactBodyAndParsesStrictResponseEnvelope() throws IOException {
        var captured = new AtomicReference<CapturedRequest>();
        HttpServer server = serve(200, """
                {"schemaVersion":"knowledge-wiki-draft-v1","modelId":"deepseek-flash",
                 "promptVersion":"knowledge-curator-v1","proposals":[]}
                """, captured);
        try {
            KnowledgeCurationRuntimeClient client = client(server);
            var response = client.curateChunk(request());

            assertEquals("deepseek-flash", response.modelId());
            assertEquals("knowledge-curator-v1", response.promptVersion());
            assertEquals(0, response.root().get("proposals").size());

            var received = captured.get();
            assertNotNull(received);
            assertEquals("POST", received.method());
            assertEquals(KnowledgeCurationRuntimeClient.PATH, received.path());
            var body = JSON.readTree(received.body());
            assertEquals("COMPILE_TEXT", body.get("jobType").asText());
            assertEquals("制度原文", body.get("chunkText").asText());
            assertEquals(1, body.get("totalChunks").asInt());
            assertEquals("java-api", received.headers().getFirst("X-Service-Id"));
            long timestamp = Long.parseLong(received.headers().getFirst("X-Timestamp"));
            var expected = SIGNER.signWithFixedParams(received.method(), received.path(), received.body(),
                    timestamp, received.headers().getFirst("X-Nonce"));
            expected.forEach((name, value) -> assertEquals(value, received.headers().getFirst(name)));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void mapsModelOutputAndUnavailableResponsesToStableCodes() throws IOException {
        HttpServer invalid = serve(502, "{\"code\":\"INVALID_MODEL_OUTPUT\"}", new AtomicReference<>());
        try {
            var failure = assertThrows(KnowledgeCurationRuntimeClient.KnowledgeCurationException.class,
                    () -> client(invalid).curateChunk(request()));
            assertEquals("INVALID_MODEL_OUTPUT", failure.errorCode());
        } finally {
            invalid.stop(0);
        }
        HttpServer unavailable = serve(503, "{\"code\":\"MODEL_UNAVAILABLE\"}", new AtomicReference<>());
        try {
            var failure = assertThrows(KnowledgeCurationRuntimeClient.KnowledgeCurationException.class,
                    () -> client(unavailable).curateChunk(request()));
            assertEquals("CURATION_MODEL_UNAVAILABLE", failure.errorCode());
        } finally {
            unavailable.stop(0);
        }
    }

    private static KnowledgeCurationRuntimeClient.CurateChunkRequest request() {
        return new KnowledgeCurationRuntimeClient.CurateChunkRequest(UUID.randomUUID(), "COMPILE_TEXT",
                0, 1, "制度原文", List.of(), List.of());
    }

    private static KnowledgeCurationRuntimeClient client(HttpServer server) {
        return new KnowledgeCurationRuntimeClient(
                "http://127.0.0.1:" + server.getAddress().getPort(), SIGNER, JSON);
    }

    private static HttpServer serve(int status, String response, AtomicReference<CapturedRequest> captured)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(KnowledgeCurationRuntimeClient.PATH, exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            captured.set(new CapturedRequest(exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(), exchange.getRequestHeaders(), body));
            byte[] bytes = response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private record CapturedRequest(String method, String path, Headers headers, byte[] body) { }
}
