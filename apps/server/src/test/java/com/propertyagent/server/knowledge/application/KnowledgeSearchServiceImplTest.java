package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeSearchServiceImplTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final KnowledgeArticleRepository repository = mock(KnowledgeArticleRepository.class);
    private final KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(repository);

    @Test
    void naturalLanguageQuestionFallsBackToRelevantPublishedArticle() {
        String question = "我是 A 栋 101 的业主，想咨询物业费收费标准和到期后的处理办法。";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("UAT-高风险事项转人工", "电梯困人、燃气泄漏和火灾必须立即转人工。"),
                article("UAT-普通漏水报修处理", "普通漏水报修需要记录房屋和漏水位置。"),
                article("UAT-停车收费标准", "停车收费标准按车辆类型计算，到期后需要续费。"),
                article("UAT-物业费计费说明", "物业费按已启用收费标准和房屋面积计算，到期后按规定提醒。")));

        var results = service.searchPublished(TENANT_ID, question, 5);

        assertEquals(1, results.size());
        assertEquals("UAT-物业费计费说明", results.get(0).title());
        verify(repository).findPublishedSearchCandidates(TENANT_ID, 100, 4000);
    }

    @Test
    void shortChinesePaymentQuestionMatchesPaymentMethodArticle() {
        String question = "物业费怎么交";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("物业费计费说明", "物业费按收费标准和房屋面积计算。"),
                article("停车费缴纳方式", "停车费可以在线下服务中心缴纳。"),
                article("物业费缴纳方式说明", "物业费可通过以下方式缴纳，具体渠道以账单说明为准。")));

        var results = service.searchPublished(TENANT_ID, question, 5);

        assertEquals(1, results.size());
        assertEquals("物业费缴纳方式说明", results.get(0).title());
    }

    @Test
    void shortChinesePaymentQuestionDoesNotTreatBillingCalculationAsPaymentMethod() {
        String question = "物业费怎么交";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("物业费计费说明", "物业费按收费标准和房屋面积计算，到期后按规定提醒。")));

        assertTrue(service.searchPublished(TENANT_ID, question, 5).isEmpty());
    }

    @Test
    void paymentRecordQuestionDoesNotMatchPaymentMethodArticle() {
        String question = "物业费缴费记录在哪里看";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("物业费缴纳方式说明", "物业费可通过物业服务中心线下缴纳。")));

        assertTrue(service.searchPublished(TENANT_ID, question, 5).isEmpty());
    }

    @Test
    void paymentStatusQuestionDoesNotMatchPaymentMethodArticle() {
        String question = "物业费支付状态是什么";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("物业费支付方式说明", "物业费可通过物业服务中心线下支付。")));

        assertTrue(service.searchPublished(TENANT_ID, question, 5).isEmpty());
    }

    @Test
    void naturalLanguageFallbackReturnsEmptyWithoutMeaningfulOverlap() {
        String question = "小区游泳池几点开放？";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("UAT-物业费计费说明", "物业费按已启用收费标准和房屋面积计算。")));

        assertTrue(service.searchPublished(TENANT_ID, question, 5).isEmpty());
    }

    @Test
    void naturalLanguageFallbackRejectsCrossTopicGenericPhrases() {
        String question = "物业费收费标准和到期后的处理办法是什么？";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("停车收费标准", "停车收费标准按车辆类型计算，到期后需要续费。")));

        assertTrue(service.searchPublished(TENANT_ID, question, 5).isEmpty());
    }

    @Test
    void naturalLanguageFallbackFailsClosedWhenTopCandidatesTie() {
        String question = "请问物业费收费标准和到期提醒是什么？";
        when(repository.searchPublished(TENANT_ID, question, 5)).thenReturn(List.of());
        when(repository.findPublishedSearchCandidates(TENANT_ID, 100, 4000)).thenReturn(List.of(
                article("物业费说明一", "物业费按照收费标准执行，到期提醒以账单为准。"),
                article("物业费说明二", "物业费按照收费标准执行，到期提醒请查看账单。")));

        assertTrue(service.searchPublished(TENANT_ID, question, 5).isEmpty());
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
