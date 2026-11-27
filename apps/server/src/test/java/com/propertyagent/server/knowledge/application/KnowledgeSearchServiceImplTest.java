package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiSearchPageRow;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiSectionRow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class KnowledgeSearchServiceImplTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    /** P018：检索必须携带服务端推导的可信范围；单测用 ROLE-001 内部员工范围。 */
    private static final WikiScope SCOPE =
            WikiScope.internalStaff(TENANT_ID, COMMUNITY_ID, Set.of("ROLE-001"));

    private final KnowledgeArticleRepository repository = mock(KnowledgeArticleRepository.class);
    private final KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(repository);

    @Test
    void naturalLanguageQuestionFallsBackToRelevantPublishedArticle() {
        String question = "我是 A 栋 101 的业主，想咨询物业费收费标准和到期后的处理办法。";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("UAT-高风险事项转人工", "电梯困人、燃气泄漏和火灾必须立即转人工。"),
                article("UAT-普通漏水报修处理", "普通漏水报修需要记录房屋和漏水位置。"),
                article("UAT-停车收费标准", "停车收费标准按车辆类型计算，到期后需要续费。"),
                article("UAT-物业费计费说明", "物业费按已启用收费标准和房屋面积计算，到期后按规定提醒。")));

        var results = service.searchPublished(SCOPE, question, 5);

        assertEquals(1, results.size());
        assertEquals("UAT-物业费计费说明", results.get(0).title());
        verify(repository).findPublishedSearchCandidates(SCOPE, 100, 4000);
    }

    @Test
    void shortChinesePaymentQuestionMatchesPaymentMethodArticle() {
        String question = "物业费怎么交";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("物业费计费说明", "物业费按收费标准和房屋面积计算。"),
                article("停车费缴纳方式", "停车费可以在线下服务中心缴纳。"),
                article("物业费缴纳方式说明", "物业费可通过以下方式缴纳，具体渠道以账单说明为准。")));

        var results = service.searchPublished(SCOPE, question, 5);

        assertEquals(1, results.size());
        assertEquals("物业费缴纳方式说明", results.get(0).title());
    }

    @Test
    void shortChinesePaymentQuestionDoesNotTreatBillingCalculationAsPaymentMethod() {
        String question = "物业费怎么交";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("物业费计费说明", "物业费按收费标准和房屋面积计算，到期后按规定提醒。")));

        assertTrue(service.searchPublished(SCOPE, question, 5).isEmpty());
    }

    @Test
    void paymentRecordQuestionDoesNotMatchPaymentMethodArticle() {
        String question = "物业费缴费记录在哪里看";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("物业费缴纳方式说明", "物业费可通过物业服务中心线下缴纳。")));

        assertTrue(service.searchPublished(SCOPE, question, 5).isEmpty());
    }

    @Test
    void paymentStatusQuestionDoesNotMatchPaymentMethodArticle() {
        String question = "物业费支付状态是什么";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("物业费支付方式说明", "物业费可通过物业服务中心线下支付。")));

        assertTrue(service.searchPublished(SCOPE, question, 5).isEmpty());
    }

    @Test
    void naturalLanguageFallbackReturnsEmptyWithoutMeaningfulOverlap() {
        String question = "小区游泳池几点开放？";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("UAT-物业费计费说明", "物业费按已启用收费标准和房屋面积计算。")));

        assertTrue(service.searchPublished(SCOPE, question, 5).isEmpty());
    }

    @Test
    void naturalLanguageFallbackRejectsCrossTopicGenericPhrases() {
        String question = "物业费收费标准和到期后的处理办法是什么？";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("停车收费标准", "停车收费标准按车辆类型计算，到期后需要续费。")));

        assertTrue(service.searchPublished(SCOPE, question, 5).isEmpty());
    }

    @Test
    void naturalLanguageFallbackFailsClosedWhenTopCandidatesTie() {
        String question = "请问物业费收费标准和到期提醒是什么？";
        when(repository.searchPublished(SCOPE, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(SCOPE, 100, 4000)).thenReturn(List.of(
                article("物业费说明一", "物业费按照收费标准执行，到期提醒以账单为准。"),
                article("物业费说明二", "物业费按照收费标准执行，到期提醒请查看账单。")));

        assertTrue(service.searchPublished(SCOPE, question, 5).isEmpty());
    }

    @Test
    void blankKeywordReturnsEmptyWithoutTouchingRepository() {
        assertTrue(service.searchPublished(SCOPE, "   ", 5).isEmpty());
        assertTrue(service.searchPublished(SCOPE, null, 5).isEmpty());
        verifyNoInteractions(repository);
    }

    @Test
    void limitIsClampedAndNeverExceedsSearchMaximum() {
        when(repository.searchPublished(eq(SCOPE), eq("物业费"), anyInt())).thenReturn(List.of());

        service.searchPublished(SCOPE, "物业费", 50);
        verify(repository).searchPublished(SCOPE, "物业费", 10);
    }

    @Test
    void searchPublishedWikiUsesDirectSqlPreFilterAndCapsMidSectionSnippetTo200Chars() {
        KnowledgeWikiRepository wikiRepo = mock(KnowledgeWikiRepository.class);
        KnowledgeSearchServiceImpl wikiService = new KnowledgeSearchServiceImpl(repository, wikiRepo, null);
        UUID pageId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();

        String longBody = "前导说明".repeat(25) + "装修押金退还需物业验收满30个工作日原路退回" + "后续补充说明".repeat(45);
        WikiSearchPageRow page = new WikiSearchPageRow(
                pageId, versionId, 3, "装修管理规定", "POLICY", "装修",
                "简短摘要", List.of("押金"), "[\"退还条件\"]");
        WikiSectionRow section = new WikiSectionRow(
                pageId, versionId, "装修管理规定", "装修", sectionId, "sec-2",
                "超长章节标题".repeat(16), List.of("装修管理规定", "退还条件"), longBody);

        when(wikiRepo.searchDirectPublishedPages(SCOPE, "装修押金", "POLICY", 50))
                .thenReturn(List.of(page));
        when(wikiRepo.listPublishedSectionsPreview(SCOPE, List.of(pageId), 4000))
                .thenReturn(List.of(section));
        when(wikiRepo.findVisibleAudiences(SCOPE, List.of(pageId)))
                .thenReturn(Map.of(pageId, List.of("OWNER", "STAFF")));

        var hits = wikiService.searchPublishedWiki(SCOPE, "装修押金", "POLICY", 5);

        assertEquals(1, hits.size());
        String snippet = hits.get(0).snippet();
        assertTrue(snippet.startsWith("..."), "中段命中应保留前省略号");
        assertTrue(snippet.endsWith("..."), "中段命中应保留后省略号");
        assertTrue(snippet.contains("装修押金"), "摘要应包含命中关键词");
        assertTrue(snippet.length() <= 200, "含省略号总长必须 <= 200，实际=" + snippet.length());
        verify(wikiRepo, never()).listPublishedSearchPages(SCOPE, "POLICY", 100);
    }

    @Test
    void searchPublishedWikiDoesNotFalseMatchJsonPunctuationInHeadings() {
        KnowledgeWikiRepository wikiRepo = mock(KnowledgeWikiRepository.class);
        KnowledgeSearchServiceImpl wikiService = new KnowledgeSearchServiceImpl(repository, wikiRepo, null);
        UUID pageId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        WikiSearchPageRow page = new WikiSearchPageRow(
                pageId, versionId, 1, "停车规范", "POLICY", "停车",
                "车位管理说明", List.of(), "[\"收费标准\",\"入场流程\"]");

        when(wikiRepo.searchDirectPublishedPages(SCOPE, "[\"", null, 50)).thenReturn(List.of(page));
        when(wikiRepo.listPublishedSectionsPreview(SCOPE, List.of(pageId), 4000)).thenReturn(List.of());
        when(wikiRepo.listPublishedSearchPages(SCOPE, null, 100)).thenReturn(List.of());

        assertTrue(wikiService.searchPublishedWiki(SCOPE, "[\"", null, 5).isEmpty());
    }

    private KnowledgeArticle article(String title, String content) {
        KnowledgeArticle article = new KnowledgeArticle();
        article.setId(UUID.randomUUID());
        article.setTitle(title);
        article.setContent(content);
        article.setCategory("UAT");
        article.setStatus("PUBLISHED");
        return article;
    }
}
