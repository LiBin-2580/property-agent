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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class StaffQueryLoopClientTest {
    @Test
    void profileSubmissionAndPollingSignTheActualWireAndNeverReplayThePost() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String previous = UUID.randomUUID().toString();
        var signer = new ServiceAuthSigner(UUID.randomUUID().toString(), previous);
        var runtimeSigner = new ServiceAuthSigner(previous);
        var proof = new AtomicInteger();
        var id = UUID.randomUUID();
        var fp = "f".repeat(64);
        var mapper = new JsonMapper();
        List<String> calls = new CopyOnWriteArrayList<>();
        var profileBody = new AtomicReference<JsonNode>();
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
                            profileBody.set(mapper.readTree(body));
                            assertEquals(
                                    "QUERY_LOOP", profileBody.get().path("purpose").asText());
                            result =
                                    "{\"modelId\":\"deepseek-flash\",\"deploymentFingerprint\":\""
                                            + fp
                                            + "\"}";
                        } else if (path.endsWith("/stop")) {
                            assertEquals("POST", method);
                            assertEquals(0, body.length);
                            exchange.sendResponseHeaders(204, -1);
                            return;
                        } else if (method.equals("POST")) {
                            status = 202;
                            startBody.set(mapper.readTree(body));
                            result = "{\"turnId\":\"" + id + "\"}";
                        } else {
                            assertEquals(0, body.length);
                            result = reply.get();
                        }
                        byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
                        if (method.equals("GET") && proof.get() > 0) {
                            var signature = runtimeSigner.signWithFixedParams(
                                    "RESPONSE", path, bytes,
                                    Long.parseLong(headers.getFirst("X-Timestamp")),
                                    proof.get() == 3 ? UUID.randomUUID().toString() : headers.getFirst("X-Nonce"));
                            exchange.getResponseHeaders().add("X-P017-Progress-Signature", signature.get("Authorization"));
                            if (proof.get() == 2) bytes = (result + "\n").getBytes(StandardCharsets.UTF_8);
                        }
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
            assertFalse(profileBody.get().has("nativeTools"));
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
            assertFalse(startBody.get().has("clarifyEnabled"));
            assertFalse(startBody.get().has("conversationContext"));
            assertFalse(startBody.get().has("nativeTools"));
            assertFalse(startBody.get().has("lastToolId"));
            assertEquals(1, startBody.get().get("roles").size());
            assertEquals("ROLE-003", startBody.get().get("roles").get(0).asText());
            assertTrue(startBody.get().get("modelCallAuditEnabled").asBoolean());
            assertEquals(7, startBody.get().path("modelConfigRevision").asInt());
            assertEquals(15, startBody.get().path("sourceFilters").path("minArrearsDays").asInt());
            assertEquals("请明确查询月份。", client.poll(id).answer());
            var withAudit = progress.substring(0, progress.length() - 1)
                    + """
                    ,"modelCallRecords":[{"callNo":1,"modelId":"deepseek-flash",
                      "promptVersion":"staff-query-loop-reason-v1","outputTokens":7,
                      "latencyMs":100,"finishReason":"stop","decisionKind":"FINAL","invalidOutput":false}]}
                    """;
            reply.set(withAudit);
            assertTrue(client.poll(id).modelCallRecords().isEmpty());
            proof.set(1);
            var call = client.poll(id).modelCallRecords().get(0);
            assertEquals(7, call.outputTokens());
            assertNull(call.inputTokens());
            reply.set(withAudit.replace("\"invalidOutput\":false", "\"invalidOutput\":\"false\""));
            assertTrue(client.poll(id).modelCallRecords().isEmpty());
            reply.set(withAudit);
            proof.set(2);
            assertTrue(client.poll(id).modelCallRecords().isEmpty());
            proof.set(3);
            assertTrue(client.poll(id).modelCallRecords().isEmpty());
            proof.set(0);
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
            var filters =
                    new StaffQueryLoopClient.Projection(
                            "2026-03", "PROPERTY_FEE", asOf, null, List.of("M01", "M02"));
            client.start(
                    new StaffQueryLoopClient.Launch(
                            id,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            "ROLE-003",
                            "这些账单的催缴呢",
                            "deepseek-flash",
                            7,
                            fp,
                            "staff-query-tools-v1",
                            "a".repeat(64),
                            null,
                            asOf,
                            true,
                            new StaffQueryLoopClient.ConversationContext(List.of(filters))));
            var signed = startBody.get();
            assertTrue(signed.get("clarifyEnabled").asBoolean());
            assertFalse(signed.has("sourceFilters"));
            assertEquals(
                    mapper.readTree(
                            """
                    {"recentTurns":[{"period":"2026-03","feeType":"PROPERTY_FEE","asOfDate":"2026-04-20","billNos":["M01","M02"]}]}
                    """),
                    signed.get("conversationContext"));
            String card =
                    """
                    {"turnId":"%s","status":"CLARIFY","modelCalls":1,"steps":[],"clarification":{
                    "field":"period","question":"要查哪个月的未缴物业费？","options":["2026-03"],"allowFreeText":true}}
                    """
                            .formatted(id);
            reply.set(card);
            assertEquals(List.of("2026-03"), client.poll(id).clarification().options());
            reply.set(card.replace("2026-03", "unexpected data"));
            assertThrows(StaffQueryLoopClient.RemoteFailure.class, () -> client.poll(id));
            assertEquals(fp, client.profile("deepseek-flash", true));
            assertTrue(profileBody.get().get("nativeTools").asBoolean());
            client.start(new StaffQueryLoopClient.Launch(id, UUID.randomUUID(), UUID.randomUUID(),
                    UUID.randomUUID(), "ROLE-003", "查三月收款", "deepseek-flash", 8, fp,
                    "staff-query-tools-v1", "a".repeat(64), null, asOf, true, true,
                    new StaffQueryLoopClient.ConversationContext(List.of(filters.filtersOnly())), true)
                    .withHistoryOptions(new StaffQueryLoopClient.HistoryOptions(true, List.of(0), null, null,
                            List.of(new StaffQueryLoopClient.TraceHint(StaffToolCatalog.UNPAID, "OK")))));
            assertTrue(startBody.get().get("nativeTools").asBoolean());
            assertTrue(startBody.get().get("summaryEnabled").asBoolean());
            assertEquals(0, startBody.get().get("summarySourceIndexes").get(0).asInt());
            assertEquals(2, startBody.get().get("toolTraceHints").get(0).size());
            reply.set("""
                    {"turnId":"%s","status":"RUNNING","modelCalls":1,"steps":[],
                     "summarySourceIndexes":[0],"modelCallRecords":[{
                      "callNo":1,"modelId":"deepseek-flash","promptVersion":"staff-query-loop-summary-v1",
                      "inputTokens":8,"outputTokens":2,"latencyMs":24,"startedOffsetMs":12,
                      "finishReason":"stop","invalidOutput":false,"purpose":"SUMMARY","estimatedCostMicrosCny":190}]}
                    """.formatted(id));
            var unsigned = client.poll(id);
            assertTrue(unsigned.summarySourceIndexes().isEmpty());
            assertTrue(unsigned.modelCallRecords().isEmpty());
            proof.set(1);
            var summary = client.poll(id);
            assertEquals(List.of(0), summary.summarySourceIndexes());
            assertEquals(190L, summary.modelCallRecords().get(0).estimatedCostMicrosCny());
            assertEquals(12, summary.modelCallRecords().get(0).startedOffsetMs());
            assertEquals("SUMMARY", summary.modelCallRecords().get(0).purpose());
            proof.set(0);
            reply.set("""
                    {"turnId":"%s","status":"RUNNING","modelCalls":1,"steps":[],
                     "activeTool":{"stepNo":1,"toolId":"fin.receipts.summary"}}
                    """.formatted(id));
            assertEquals(new StaffQueryLoopClient.ActiveTool(1, "fin.receipts.summary"),
                    client.poll(id).activeTool());
            reply.set(reply.get().replace("\"stepNo\":1", "\"stepNo\":2"));
            assertThrows(StaffQueryLoopClient.RemoteFailure.class, () -> client.poll(id));
            client.stop(id);
            assertTrue(calls.contains("POST /internal/runtime/staff-assistant/query-loop/turns/" + id + "/stop"));
            assertNull(unexpected.get());
        } finally {
            server.stop(0);
        }
    }
}
