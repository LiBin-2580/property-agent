package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeSectionDraft;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 确定性章节切分器单元测试（P018 §4.3）。
 *
 * <p>覆盖 H1/H2/H3 切分与 heading_path、无标题段落聚合（≤800 字符）、
 * 超长标题按 code point 截断（对齐 {@code VARCHAR(300)}）以及行尾空白归一。</p>
 */
class SectionSplitterServiceTest {

    private final SectionSplitterService splitter = new SectionSplitterService();

    @Test
    void splitsMarkdownHeadingsWithPathsAndH2Index() {
        SectionSplitterService.SplitResult result = splitter.split("""
                # 小区装修管理

                总则说明段落。

                ## 装修申请

                申请人需提交材料。

                ### 材料清单

                - 身份证
                - 装修方案

                ## 施工时间

                工作日 9:00-18:00。
                """);

        List<KnowledgeSectionDraft> sections = result.sections();
        assertEquals(4, sections.size());
        assertEquals("小区装修管理", sections.get(0).heading());
        assertEquals(List.of("小区装修管理"), sections.get(0).headingPath());
        assertEquals("装修申请", sections.get(1).heading());
        assertEquals(List.of("小区装修管理", "装修申请"), sections.get(1).headingPath());
        assertEquals(List.of("小区装修管理", "装修申请", "材料清单"), sections.get(2).headingPath());
        assertEquals(List.of("小区装修管理", "施工时间"), sections.get(3).headingPath());
        assertEquals(List.of("装修申请", "施工时间"), result.h2Headings());
        assertEquals(List.of("sec-1", "sec-2", "sec-3", "sec-4"),
                sections.stream().map(KnowledgeSectionDraft::anchor).toList());
        assertTrue(sections.get(0).content().startsWith("# 小区装修管理"));
        assertTrue(sections.get(1).content().endsWith("申请人需提交材料。"), "行尾空白必须归一");
        assertEquals(64, sections.get(1).contentHash().length());
    }

    @Test
    void aggregatesPlainParagraphsUpToEightHundredCodePoints() {
        String first = "物业费按建筑面积计算。".repeat(30);
        String second = "逾期缴纳按约定承担违约责任。".repeat(25);
        SectionSplitterService.SplitResult result = splitter.split(first + "\n\n" + second);

        assertEquals(1, result.sections().size(), "两段合计不超过 800 字符应合并为单章节");
        assertTrue(result.sections().get(0).charCount() <= 800);
        assertTrue(result.h2Headings().isEmpty());
    }

    @Test
    void aggregatesByCodePointsNotUtf16Units() {
        // 每段 399 个 emoji：UTF-16 长度 798，但 code point 只有 399；
        // code point 口径下 399 + 2 + 399 = 800，必须合并为一节。
        String paragraph = "🏢".repeat(399);
        SectionSplitterService.SplitResult result = splitter.split(paragraph + "\n\n" + paragraph);

        assertEquals(1, result.sections().size());
        assertEquals(800, result.sections().get(0).charCount());
    }

    @Test
    void truncatesOverlongHeadingToColumnWidth() {
        String longTitle = "长".repeat(400);
        SectionSplitterService.SplitResult result = splitter.split("# " + longTitle + "\n\n正文");

        assertEquals(1, result.sections().size());
        assertEquals(300, result.sections().get(0).heading().codePointCount(
                0, result.sections().get(0).heading().length()));
        assertEquals(300, result.sections().get(0).headingPath().get(0).length());
    }

    @Test
    void emptyContentYieldsNoSections() {
        assertEquals(0, splitter.split("").sections().size());
        assertEquals(0, splitter.split("   \n\n  ").sections().size());
    }
}
