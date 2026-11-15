package com.propertyagent.server.knowledge.application;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeStaffReadToolsTest {
    @Test
    void includesLateBodyMatchUsingCaseInsensitiveCodePointSafeWindow() {
        String text = "😀".repeat(200) + "请先出示 Parking Pass。" + "📄".repeat(200);

        String result = KnowledgeStaffReadTools.excerpt(text, "parking pass");

        assertThat(result).startsWith("…😀").contains("请先出示 Parking Pass。").endsWith("📄…");
        assertThat(result.codePointCount(0, result.length())).isEqualTo(162);
    }

    @Test
    void keepsOpeningExcerptWhenOnlyTitleOrCategoryMatches() {
        String opening = "开".repeat(160);

        assertThat(KnowledgeStaffReadTools.excerpt(opening + "正文末尾", "仅标题匹配的词"))
                .isEqualTo(opening + "…");
    }
}
