package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.dto.KnowledgeArticlePage;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleEventMapper;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeCurationJobRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 知识列表参数校验与共查询参数单元行为（P016-B04 11.b，TEST-KB-002；P018 扩展）。
 *
 * <p>校验失败一律 code=VALIDATION_FAILED、detail 固定“知识列表查询参数无效”，
 * 不含 rejectedValue/查询词（契约 listKnowledgeArticles 400）。</p>
 */
class KnowledgeArticleApplicationServiceTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OPERATOR = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private KnowledgeArticleRepository repository;
    private KnowledgeReadAccessService readAccess;
    private KnowledgeArticleApplicationService service;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(KnowledgeArticleRepository.class);
        readAccess = Mockito.mock(KnowledgeReadAccessService.class);
        service = new KnowledgeArticleApplicationService(repository,
                Mockito.mock(KnowledgeArticleEventMapper.class),
                Mockito.mock(KnowledgeRevisionRepository.class),
                Mockito.mock(KnowledgeAudienceRepository.class),
                Mockito.mock(KnowledgeLinkRepository.class),
                Mockito.mock(KnowledgePageBootstrapService.class),
                new SectionSplitterService(),
                new KnowledgeContentGuardService(),
                Mockito.mock(KnowledgeCitationVerifierService.class),
                readAccess,
                Mockito.mock(KnowledgeCurationJobRepository.class),
                Mockito.mock(AuditEventService.class));
        TenantContext context = new TenantContext(TENANT, COMMUNITY, OPERATOR);
        TenantContext.set(context);
        managerAccess(context);
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        TenantContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private void managerAccess(TenantContext context) {
        when(readAccess.resolve()).thenReturn(
                new KnowledgeReadAccessService.ReadAccess(context, true, Set.of("ROLE-001")));
        when(readAccess.canQueryStatus(any(), any())).thenReturn(true);
    }

    private void stubEmptyPage() {
        when(repository.countArticles(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);
        when(repository.listArticles(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyLong(), anyInt())).thenReturn(List.of());
    }

    @Test
    void defaultsAppliedWhenAllParamsOmitted() {
        stubEmptyPage();

        KnowledgeArticlePage page = service.listKnowledgeArticles(null, null, null, null, null, null, null, null);

        assertEquals(0L, page.offset());
        assertEquals(20, page.limit());
        assertEquals(0L, page.total());
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"));
    }

    @Test
    void keywordTrimmedAndBlankBecomesNull() {
        stubEmptyPage();

        service.listKnowledgeArticles(null, "  缴费  ", null, null, null, null, null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), eq("缴费"), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"));

        service.listKnowledgeArticles(null, "   ", null, null, null, null, null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"));
    }

    @Test
    void categoryNotTrimmedAndEmptyStringPreserved() {
        stubEmptyPage();

        service.listKnowledgeArticles(null, null, " 财务 ", null, null, null, null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), eq(" 财务 "),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"));

        service.listKnowledgeArticles(null, null, "", null, null, null, null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), eq(""),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"));
    }

    @Test
    void explicitStatusAudienceAndPageTypePassedThrough() {
        stubEmptyPage();

        for (String status : List.of("DRAFT", "PUBLISHED", "DISABLED")) {
            service.listKnowledgeArticles(status, null, null, "OWNER", "FAQ", null, null, null);
            verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), eq(status), isNull(), isNull(),
                    eq("OWNER"), eq("FAQ"), isNull(), isNull(), eq("ROLE-001"));
        }
    }

    @Test
    void invalidParamsThrowFixedSafe400() {
        List<String[]> badInputs = List.of(
                new String[]{"offset", "-1"}, new String[]{"offset", "abc"},
                new String[]{"offset", "99999999999999999999"},
                new String[]{"limit", "0"}, new String[]{"limit", "101"},
                new String[]{"limit", "1.5"}, new String[]{"limit", "abc"},
                new String[]{"status", ""}, new String[]{"status", "NOT_A_STATUS"},
                new String[]{"category", "c".repeat(65)},
                new String[]{"audience", "PUBLIC"},
                new String[]{"pageType", "WIKI"},
                new String[]{"revisionStatus", "REJECTED"});

        for (String[] bad : badInputs) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.listKnowledgeArticles(
                            "status".equals(bad[0]) ? bad[1] : null,
                            null,
                            "category".equals(bad[0]) ? bad[1] : null,
                            "audience".equals(bad[0]) ? bad[1] : null,
                            "pageType".equals(bad[0]) ? bad[1] : null,
                            "revisionStatus".equals(bad[0]) ? bad[1] : null,
                            "offset".equals(bad[0]) ? bad[1] : null,
                            "limit".equals(bad[0]) ? bad[1] : null),
                    "输入应拒绝: " + bad[0] + "=" + bad[1]);
            assertEquals("VALIDATION_FAILED", ex.getCode());
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
            assertEquals("知识列表查询参数无效", ex.getMessage());
            if (!bad[1].isEmpty()) {
                assertTrue(!ex.getMessage().contains(bad[1]),
                        "固定 detail 不得携带 rejectedValue: " + bad[1]);
            }
        }
    }

    @Test
    void offsetLimitSemantics() {
        stubEmptyPage();

        service.listKnowledgeArticles(null, null, null, null, null, null, "9223372036854775807", "100");
        verify(repository).listArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"), eq(Long.MAX_VALUE), eq(100));

        service.listKnowledgeArticles(null, null, null, null, null, null, "0", "1");
        verify(repository).listArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq("ROLE-001"), eq(0L), eq(1));
    }

    @Test
    void countAndPageShareSamePredicate() {
        when(repository.countArticles(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1L);
        when(repository.listArticles(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyLong(), anyInt())).thenReturn(List.of());

        KnowledgeArticlePage page = service.listKnowledgeArticles(
                "PUBLISHED", "缴费", "财务", "OWNER", "POLICY", null, null, null);

        assertEquals(1L, page.total());
        // count 与 page 必须同谓词（keyword/category/status/audience/pageType/双域完全一致）
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), eq("缴费"), eq("财务"),
                eq("OWNER"), eq("POLICY"), isNull(), isNull(), eq("ROLE-001"));
        verify(repository).listArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), eq("缴费"), eq("财务"),
                eq("OWNER"), eq("POLICY"), isNull(), isNull(), eq("ROLE-001"), eq(0L), eq(20));
    }

    @Test
    void nonManagerDraftOrDisabledQueryReturnsEmptyWithoutRepositoryHit() {
        TenantContext context = new TenantContext(TENANT, COMMUNITY, OPERATOR);
        when(readAccess.resolve()).thenReturn(new KnowledgeReadAccessService.ReadAccess(
                context, false, Set.of("ROLE-002")));
        when(readAccess.canQueryStatus(any(), any())).thenCallRealMethod();

        KnowledgeArticlePage draft = service.listKnowledgeArticles(
                "DRAFT", null, null, null, null, null, null, null);
        KnowledgeArticlePage disabled = service.listKnowledgeArticles(
                "DISABLED", null, null, null, null, null, null, null);

        assertEquals(0L, draft.total());
        assertTrue(draft.items().isEmpty());
        assertEquals(0L, disabled.total());
        assertTrue(disabled.items().isEmpty());
        verify(repository, Mockito.never()).countArticles(any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any());
    }

    @Test
    void nonManagerListForcesPublishedVisibilityPredicate() {
        TenantContext context = new TenantContext(TENANT, COMMUNITY, OPERATOR);
        when(readAccess.resolve()).thenReturn(new KnowledgeReadAccessService.ReadAccess(
                context, false, Set.of("ROLE-002")));
        when(readAccess.canQueryStatus(any(), any())).thenCallRealMethod();
        stubEmptyPage();

        service.listKnowledgeArticles(null, null, null, null, null, null, null, null);

        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), isNull(), isNull(),
                isNull(), isNull(), isNull(), eq("OWNER,STAFF"), eq("ROLE-002"));
    }

    @Test
    void missingContextIsUnauthenticated() {
        TenantContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        when(readAccess.resolve()).thenThrow(new BusinessException("UNAUTHENTICATED",
                HttpStatus.UNAUTHORIZED, "请重新登录"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.listKnowledgeArticles(null, null, null, null, null, null, null, null));
        assertEquals("UNAUTHENTICATED", ex.getCode());
    }
}
