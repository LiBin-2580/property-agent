package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 编辑知识页请求（契约 KnowledgeArticleUpdateRequest，P018 扩展）。
 *
 * <p>P018 语义：编辑已发布/已停用页只创建或更新唯一活跃 DRAFT 修订版，
 * 不改变对外发布内容、投影列与 Lock Version；编辑草稿页同步草稿投影。
 * 请求不携带客户端 version（服务端行锁 + 状态机兜底）。</p>
 */
public record KnowledgeArticleUpdateRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank String content,
        @Size(max = 64) String category,
        @Pattern(regexp = "FAQ|POLICY|SOP|TROUBLESHOOTING|GLOSSARY",
                message = "知识页类型无效") String pageType,
        @Size(max = 300) String summary,
        List<@Size(max = 100) String> aliases) {
}
