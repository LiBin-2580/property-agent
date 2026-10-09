package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.dto.KnowledgeArticlePage;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleEventMapper;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;

import java.util.List;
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
 * 知识列表参数校验与共查询参数单元行为（P016-B04 11.b，TEST-KB-002）。
 *
 * <p>校验失败一律 code=VALIDATION_FAILED、detail 固定“知识列表查询参数无效”，
 * 不含 rejectedValue/查询词（契约 listKnowledgeArticles 400）。</p>
 */
class KnowledgeArticleApplicationServiceTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private KnowledgeArticleRepository repository;
    private KnowledgeArticleApplicationService service;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(KnowledgeArticleRepository.class);
        service = new KnowledgeArticleApplicationService(repository,
                Mockito.mock(KnowledgeArticleEventMapper.class));
        TenantContext.set(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        TenantContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void defaultsAppliedWhenAllParamsOmitted() {
        when(repository.countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull()))
                .thenReturn(0L);
        when(repository.listArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                eq(0L), eq(20))).thenReturn(List.of());

        KnowledgeArticlePage page = service.listKnowledgeArticles(null, null, null, null, null);

        assertEquals(0L, page.offset());
        assertEquals(20, page.limit());
        assertEquals(0L, page.total());
    }

    @Test
    void keywordTrimmedAndBlankBecomesNull() {
        when(repository.countArticles(any(), any(), any(), any(), any())).thenReturn(0L);
        when(repository.listArticles(any(), any(), any(), any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of());

        service.listKnowledgeArticles(null, "  缴费  ", null, null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), eq("缴费"), isNull());

        service.listKnowledgeArticles(null, "   ", null, null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull());
    }

    @Test
    void categoryNotTrimmedAndEmptyStringPreserved() {
        when(repository.countArticles(any(), any(), any(), any(), any())).thenReturn(0L);
        when(repository.listArticles(any(), any(), any(), any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of());

        service.listKnowledgeArticles(null, null, " 财务 ", null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), eq(" 财务 "));

        service.listKnowledgeArticles(null, null, "", null, null);
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), eq(""));
    }

    @Test
    void explicitStatusPassedThrough() {
        when(repository.countArticles(any(), any(), any(), any(), any())).thenReturn(0L);
        when(repository.listArticles(any(), any(), any(), any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of());

        for (String status : List.of("DRAFT", "PUBLISHED", "DISABLED")) {
            service.listKnowledgeArticles(status, null, null, null, null);
            verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), eq(status), isNull(), isNull());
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
                new String[]{"category", "c".repeat(65)});

        for (String[] bad : badInputs) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.listKnowledgeArticles(
                            "offset".equals(bad[0]) ? null : badValue(bad, "status"),
                            null,
                            "category".equals(bad[0]) ? bad[1] : null,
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

    private static String badValue(String[] bad, String field) {
        return field.equals(bad[0]) ? bad[1] : null;
    }

    @Test
    void offsetLimitSemantics() {
        when(repository.countArticles(any(), any(), any(), any(), any())).thenReturn(0L);
        when(repository.listArticles(any(), any(), any(), any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of());

        // 上限 100 与下限 1 合法
        service.listKnowledgeArticles(null, null, null, "9223372036854775807", "100");
        verify(repository).listArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                eq(Long.MAX_VALUE), eq(100));

        service.listKnowledgeArticles(null, null, null, "0", "1");
        verify(repository).listArticles(eq(TENANT), eq(COMMUNITY), isNull(), isNull(), isNull(),
                eq(0L), eq(1));
    }

    @Test
    void countAndPageShareSamePredicate() {
        when(repository.countArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), eq("缴费"), eq("财务")))
                .thenReturn(1L);
        when(repository.listArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), eq("缴费"), eq("财务"),
                eq(0L), eq(20))).thenReturn(List.of());

        KnowledgeArticlePage page = service.listKnowledgeArticles("PUBLISHED", "缴费", "财务", null, null);

        assertEquals(1L, page.total());
        // count 与 page 必须同谓词（keyword/category/status/双域完全一致）
        verify(repository).countArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), eq("缴费"), eq("财务"));
        verify(repository).listArticles(eq(TENANT), eq(COMMUNITY), eq("PUBLISHED"), eq("缴费"), eq("财务"),
                eq(0L), eq(20));
    }

    @Test
    void missingContextIsUnauthenticated() {
        TenantContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.listKnowledgeArticles(null, null, null, null, null));
        assertEquals("UNAUTHENTICATED", ex.getCode());
    }
}
