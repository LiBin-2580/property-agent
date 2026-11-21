package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.agentbridge.financechat.FinanceChatService;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

class StaffQueryLoopClientTest {
    @Test
    void profileSubmissionAndPollingSignTheActualWireAndNeverReplayThePost() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var signer = new ServiceAuthSigner(UUID.randomUUID().toString());
        var id = UUID.randomUUID();
        var fp = "f".repeat(64);
        var mapper = new JsonMapper();
        List<String> calls = new CopyOnWriteArrayList<>();
        var startBody = new AtomicReference<JsonNode>();
        var unexpected = new AtomicReference<Throwable>();
        String progress =
                "{\"turnId\":\""
                        + id
                        + "\",\"status\":\"SUCCEEDED\",\"steps\":[],\"modelCalls\":1,\"answer\":\"请明确查询月份。\"}";
        var reply = new AtomicReference<>(progress);
        server.createContext(
                "/",
                exchange -> {
                    try {
                        var body = exchange.getRequestBody().readAllBytes();
                        String method = exchange.getRequestMethod(),
                                path = exchange.getRequestURI().getPath();
                        var headers = exchange.getRequestHeaders();
                        var authentic =
                                signer.signWithFixedParams(
                                        method,
                                        path,
                                        body,
                                        Long.parseLong(headers.getFirst("X-Timestamp")),
                                        headers.getFirst("X-Nonce"));
                        for (var h : authentic.entrySet())
                            assertEquals(h.getValue(), headers.getFirst(h.getKey()));
                        calls.add(method + " " + path);
                        String result;
                        int status = 200;
                        if (path.endsWith("/deployment-profile")) {
                            assertEquals(
                                    "QUERY_LOOP", mapper.readTree(body).path("purpose").asText());
                            result =
                                    "{\"modelId\":\"deepseek-flash\",\"deploymentFingerprint\":\""
                                            + fp
                                            + "\"}";
                        } else if (method.equals("POST")) {
                            status = 202;
                            startBody.set(mapper.readTree(body));
                            result = "{\"turnId\":\"" + id + "\"}";
                        } else {
                            assertEquals(0, body.length);
                            result = reply.get();
                        }
                        byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(status, bytes.length);
                        exchange.getResponseBody().write(bytes);
                    } catch (Throwable t) {
                        unexpected.set(t);
                        exchange.sendResponseHeaders(500, -1);
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        try {
            var client =
                    new StaffQueryLoopClient(
                            "http://127.0.0.1:" + server.getAddress().getPort(), signer);
            assertEquals(fp, client.profile("deepseek-flash"));
            var asOf = LocalDate.of(2026, 4, 20);
            client.start(
                    new StaffQueryLoopClient.Launch(
                            id,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            "ROLE-003",
                            "合成问题",
                            "deepseek-flash",
                            7,
                            fp,
                            "staff-query-tools-v1",
                            "a".repeat(64),
                            new FinanceChatService.Filters("2026-03", "PROPERTY_FEE", asOf, 15),
                            asOf));
            assertEquals(7, startBody.get().path("modelConfigRevision").asInt());
            assertEquals(15, startBody.get().path("sourceFilters").path("minArrearsDays").asInt());
            assertEquals("请明确查询月份。", client.poll(id).answer());
            reply.set(progress.replace("\"modelCalls\":1", "\"modelCalls\":15"));
            assertEquals(
                    "INVALID_PROGRESS",
                    assertThrows(StaffQueryLoopClient.RemoteFailure.class, () -> client.poll(id))
                            .code());
            assertNull(unexpected.get());
            assertEquals(
                    1,
                    calls.stream()
                            .filter(
                                    x ->
                                            x.equals(
                                                    "POST /internal/runtime/staff-assistant/query-loop/turns"))
                            .count());
        } finally {
            server.stop(0);
        }
    }
}
