package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.knowledge.dto.KnowledgeDocumentImportResponse;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentImportUnknownCommitTest {

    @Test
    void committedSuccessObservedAfterLostCommitAcknowledgementDoesNotDeleteObject(@TempDir Path tempRoot)
            throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID communityId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        UUID articleId = UUID.randomUUID();
        String objectKey = "knowledge-import/" + tenantId + "/" + communityId + "/" + UUID.randomUUID();
        String title = "提交确认丢失";
        String rawKey = "unknown-commit-key";
        byte[] payload = "%PDF-1.7\nopaque bytes".getBytes(StandardCharsets.US_ASCII);

        DocumentImportKeyCodec codec = new DocumentImportKeyCodec();
        String physicalKey = codec.physicalKey(tenantId, communityId, actorId,
                DocumentImportKeyCodec.OPERATION_ID, rawKey);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        String requestHash = codec.requestFingerprint(sha256, "pdf", payload.length, title, null);
        Instant createdAt = Instant.now();
        String successJson = "{\"success\":true}";
        KnowledgeDocumentImportResponse successResponse = new KnowledgeDocumentImportResponse(articleId, title,
                null, "DRAFT", "pdf", createdAt);
        AtomicReference<DocumentImportCredential> latest = new AtomicReference<>(new DocumentImportCredential(
                tenantId, physicalKey, communityId, actorId, requestHash, "PROCESSING", objectKey, false,
                claimToken, createdAt.plusSeconds(60), null, null, createdAt.plusSeconds(86400), createdAt,
                true, true));

        DocumentImportCredentialRepository credentials = mock(DocumentImportCredentialRepository.class);
        when(credentials.tryClaim(eq(tenantId), eq(communityId), eq(actorId), eq(physicalKey), eq(requestHash),
                any(UUID.class), anyString())).thenReturn(Optional.of(latest.get()));
        when(credentials.markObjectPending(tenantId, physicalKey, claimToken)).thenReturn(1);
        when(credentials.markCompleted(eq(tenantId), eq(physicalKey), eq(claimToken), anyString()))
                .thenAnswer(call -> {
                    String response = call.getArgument(3);
                    latest.set(new DocumentImportCredential(tenantId, physicalKey, communityId, actorId,
                            requestHash, "COMPLETED", objectKey, false, claimToken, createdAt.plusSeconds(60),
                            null, response, createdAt.plusSeconds(86400), createdAt, false, true));
                    return 1;
                });
        when(credentials.find(tenantId, physicalKey)).thenAnswer(call -> Optional.of(latest.get()));
        when(credentials.successSourceVisible(tenantId, communityId, articleId, claimToken)).thenReturn(true);

        DocumentImportDatabaseTransactions transactions = mock(DocumentImportDatabaseTransactions.class);
        when(transactions.run(any(TenantContext.class), any(DocumentImportRequestBudget.class), any(Supplier.class)))
                .thenAnswer(call ->
                ((Supplier<?>) call.getArgument(2)).get());
        doAnswer(call -> {
            ((Runnable) call.getArgument(2)).run();
            throw new IllegalStateException("模拟提交已生效但确认丢失");
        }).when(transactions).run(any(TenantContext.class), any(DocumentImportRequestBudget.class),
                any(Runnable.class));

        DocumentImportParserProcess parser = mock(DocumentImportParserProcess.class);
        when(parser.parse(any(DocumentImportTempFile.class), any(DocumentImportRequestBudget.class)))
                .thenReturn("提取正文仅用于本次草稿");
        KnowledgeArticleRepository articles = mock(KnowledgeArticleRepository.class);
        CurrentActorService actors = mock(CurrentActorService.class);
        when(actors.currentInternalActor()).thenReturn(Optional.of(new CurrentActorService.InternalActor(
                actorId, "测试人员", List.of("ROLE-001"))));
        AuditEventService audits = mock(AuditEventService.class);
        when(audits.append(any())).thenReturn(UUID.randomUUID());
        DocumentImportObjectStorage objects = mock(DocumentImportObjectStorage.class);
        ObjectMapper json = mock(ObjectMapper.class);
        when(json.writeValueAsString(any())).thenReturn(successJson);
        when(json.readValue(successJson, KnowledgeDocumentImportResponse.class)).thenReturn(successResponse);

        DocumentImportTempFileService tempFiles = new DocumentImportTempFileService(tempRoot.toString());
        DocumentImportActivityRegistry activity = new DocumentImportActivityRegistry();
        DocumentSourceWorkflow workflow = new DocumentSourceWorkflow(tempFiles, parser, credentials,
                transactions, activity, objects, json);
        KnowledgeDocumentImportApplicationService service = new KnowledgeDocumentImportApplicationService(
                codec, credentials, transactions, workflow, articles,
                mock(com.propertyagent.server.knowledge.application.KnowledgePageBootstrapService.class),
                actors, audits, json);
        TenantContext scope = new TenantContext(tenantId, communityId, actorId);
        try (TenantContext.Scope ignored = TenantContext.bind(scope)) {
            SourceWorkflowOutcome<KnowledgeDocumentImportResponse> outcome = service.importDocument(
                    new MockMultipartFile("file", "private.pdf", "application/pdf", payload), title, null, rawKey);
            assertEquals(true, outcome.replayed());
            assertNotNull(outcome.success());
            assertEquals(articleId, outcome.success().articleId());
        }
        verify(objects).put(any(Path.class), eq((long) payload.length), eq("pdf"), eq(objectKey),
                any(DocumentImportRequestBudget.class));
        verify(objects, never()).delete(anyString());
        verify(credentials).successSourceVisible(tenantId, communityId, articleId, claimToken);
    }
}
