package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class KnowledgeStaffReadTools implements StaffReadToolSource {
    private static final int EXCERPT_LENGTH = 160;
    private static final int LEADING_CONTEXT = 40;
    private static final List<Tool> TOOLS = List.of(
            new Tool("published_knowledge", "查询已发布的物业知识条目及其摘要", ADMIN_STAFF,
                    Map.of("keyword", "标题或内容搜索关键词", "category", "知识分类"))
    );

    private final KnowledgeArticleApplicationService knowledge;

    KnowledgeStaffReadTools(KnowledgeArticleApplicationService knowledge) {
        this.knowledge = knowledge;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        String keyword = string(filters, "keyword");
        var result = knowledge.listKnowledgeArticles("PUBLISHED", keyword,
                string(filters, "category"), Long.toString(offset(page)), Integer.toString(LIMIT));
        return List.of(page("已发布知识", "admin-knowledge", columns("title", "标题", "category", "分类",
                        "published", "发布时间", "excerpt", "正文片段"), result.items().stream().map(item -> row(item.id(),
                        "title", item.title(), "category", item.category(), "published", item.publishedAt(),
                        "excerpt", excerpt(item.content(), keyword))).toList(), result.total(), page));
    }

    static String excerpt(String value, String keyword) {
        if (value == null) return null;
        int length = value.codePointCount(0, value.length());
        if (length <= EXCERPT_LENGTH) return value;

        int start = 0;
        if (keyword != null && !keyword.isBlank()) {
            int match = findKeyword(value, keyword);
            if (match >= 0) {
                int matchAt = value.codePointCount(0, match);
                int keywordLength = keyword.codePointCount(0, keyword.length());
                int leadingContext = Math.min(LEADING_CONTEXT, Math.max(0, EXCERPT_LENGTH - keywordLength));
                start = Math.min(length - EXCERPT_LENGTH, Math.max(0, matchAt - leadingContext));
            }
        }
        int first = value.offsetByCodePoints(0, start);
        int last = value.offsetByCodePoints(first, EXCERPT_LENGTH);
        return (first == 0 ? "" : "…") + value.substring(first, last) + (last == value.length() ? "" : "…");
    }

    private static int findKeyword(String value, String keyword) {
        int lastStart = value.length() - keyword.length();
        for (int index = 0; index <= lastStart; index = value.offsetByCodePoints(index, 1)) {
            if (value.regionMatches(true, index, keyword, 0, keyword.length())) return index;
        }
        return -1;
    }
}
