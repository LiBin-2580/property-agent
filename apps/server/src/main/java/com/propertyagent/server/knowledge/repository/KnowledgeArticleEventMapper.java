package com.propertyagent.server.knowledge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.knowledge.domain.KnowledgeArticleEvent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识库发布/停用事件 Mapper（只追加，spec 假设 5）。
 *
 * <p>事件由 ApplicationService 在 publish/disable 同事务内经本 Mapper 直接
 * insert，不建独立 Repository（无复杂查询）。</p>
 */
@Mapper
public interface KnowledgeArticleEventMapper extends BaseMapper<KnowledgeArticleEvent> {
}