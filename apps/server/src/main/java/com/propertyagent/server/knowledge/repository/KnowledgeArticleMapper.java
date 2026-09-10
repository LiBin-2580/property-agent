package com.propertyagent.server.knowledge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识库条目 Mapper（FR-CS-001）。
 */
@Mapper
public interface KnowledgeArticleMapper extends BaseMapper<KnowledgeArticle> {
}
