package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeArticleEvent;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeArticlePage;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleUpdateRequest;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleEventMapper;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * 知识库应用服务（FR-CS-001；状态机 STATE-KB-001；BR-008）。
 *
 * <p>publish/disable 采用乐观锁 version 校验（低频单操作，契约无 If-Match，
 * 无需行锁；与 P004-M3-3 接管行锁策略区分）；事件与条目同事务写入（只追加）。</p>
 */
@Service
public class KnowledgeArticleApplicationService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeArticleApplicationService.class);

    private static final String STATUS_DRAFT = "DRAFT";
    private static final String STATUS_PUBLISHED = "PUBLISHED";
    private static final String STATUS_DISABLED = "DISABLED";

    private final KnowledgeArticleRepository repository;
    private final KnowledgeArticleEventMapper eventMapper;

    public KnowledgeArticleApplicationService(KnowledgeArticleRepository repository,
                                              KnowledgeArticleEventMapper eventMapper) {
        this.repository = repository;
        this.eventMapper = eventMapper;
    }

    /** 新建知识条目（契约 createKnowledgeArticle，ROLE-001；初始 DRAFT，version=0）。 */
    @Transactional
    public KnowledgeArticleResponse createKnowledgeArticle(KnowledgeArticleCreateRequest request) {
        TenantContext ctx = requireContext();
        KnowledgeArticle article = new KnowledgeArticle();
        article.setId(UUID.randomUUID());
        article.setTenantId(ctx.tenantId());
        article.setCommunityId(ctx.communityId());
        article.setTitle(request.title().trim());
        article.setContent(request.content().trim());
        article.setCategory(blankToNull(request.category()));
        article.setStatus(STATUS_DRAFT);
        article.setVersion(0L);
        article.setCreatedBy(ctx.operatorId());
        article.setCreatedAt(Instant.now());
        article.setUpdatedBy(ctx.operatorId());
        article.setUpdatedAt(Instant.now());
        repository.insertArticle(article);
        log.info("创建知识条目 operatorId={} articleId={} title={}", ctx.operatorId(), article.getId(), article.getTitle());
        return toResponse(article);
    }

    /** 编辑知识条目（契约 updateKnowledgeArticle，ROLE-001；版本递增 + 服务端乐观锁）。 */
    @Transactional
    public KnowledgeArticleResponse updateKnowledgeArticle(UUID articleId, KnowledgeArticleUpdateRequest request) {
        TenantContext ctx = requireContext();
        KnowledgeArticle article = repository.findArticleById(ctx.tenantId(), articleId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "knowledge_article", articleId, "updateKnowledgeArticle");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在");
                });
        article.setTitle(request.title().trim());
        article.setContent(request.content().trim());
        article.setCategory(blankToNull(request.category()));
        if (STATUS_PUBLISHED.equals(article.getStatus())) {
            // 假设 2：PUBLISHED 编辑 → 回 DRAFT 并清空发布时间（需重新发布生效，BR-008）
            article.setStatus(STATUS_DRAFT);
            article.setPublishedAt(null);
            article.setPublishedBy(null);
        }
        article.setUpdatedBy(ctx.operatorId());
        article.setUpdatedAt(Instant.now());
        if (repository.updateArticle(article) == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        log.info("编辑知识条目 operatorId={} articleId={} status={}", ctx.operatorId(), articleId, article.getStatus());
        return toResponse(article);
    }

    /** 发布知识条目（契约 publishKnowledgeArticle，ROLE-001；DRAFT/DISABLED→PUBLISHED，STATE-KB-001）。 */
    @Transactional
    public KnowledgeArticleResponse publishKnowledgeArticle(UUID articleId) {
        TenantContext ctx = requireContext();
        KnowledgeArticle article = repository.findArticleById(ctx.tenantId(), articleId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "knowledge_article", articleId, "publishKnowledgeArticle");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在");
                });
        if (!STATUS_DRAFT.equals(article.getStatus()) && !STATUS_DISABLED.equals(article.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅草稿或已停用状态可发布");
        }
        String fromStatus = article.getStatus();
        Instant now = Instant.now();
        article.setStatus(STATUS_PUBLISHED);
        article.setPublishedAt(now);
        article.setPublishedBy(ctx.operatorId());
        article.setUpdatedBy(ctx.operatorId());
        article.setUpdatedAt(now);
        if (repository.updateArticle(article) == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        insertEvent(ctx, article, "PUBLISHED", fromStatus);
        log.info("发布知识条目 operatorId={} articleId={} version={}", ctx.operatorId(), articleId, article.getVersion());
        return toResponse(article);
    }

    /** 停用知识条目（契约 disableKnowledgeArticle，ROLE-001；仅 PUBLISHED→DISABLED）。 */
    @Transactional
    public KnowledgeArticleResponse disableKnowledgeArticle(UUID articleId) {
        TenantContext ctx = requireContext();
        KnowledgeArticle article = repository.findArticleById(ctx.tenantId(), articleId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "knowledge_article", articleId, "disableKnowledgeArticle");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在");
                });
        if (!STATUS_PUBLISHED.equals(article.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅已发布状态可停用");
        }
        Instant now = Instant.now();
        String fromStatus = article.getStatus();
        article.setStatus(STATUS_DISABLED);
        article.setUpdatedBy(ctx.operatorId());
        article.setUpdatedAt(now);
        if (repository.updateArticle(article) == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        insertEvent(ctx, article, "DISABLED", fromStatus);
        log.info("停用知识条目 operatorId={} articleId={} version={}", ctx.operatorId(), articleId, article.getVersion());
        return toResponse(article);
    }

    /** 知识条目详情（契约 getKnowledgeArticle，ROLE-001/002/003）。 */
    @Transactional(readOnly = true)
    public KnowledgeArticleResponse getKnowledgeArticle(UUID articleId) {
        TenantContext ctx = requireContext();
        return repository.findArticleById(ctx.tenantId(), articleId)
                .map(this::toResponse)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "knowledge_article", articleId, "getKnowledgeArticle");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在");
                });
    }

    /**
     * 知识条目分页列表（契约 listKnowledgeArticles，ROLE-001/002/003；BR-035/FR-CS-012）。
     *
     * <p>只读 REPEATABLE_READ：count 与 page 在同一连接、同一快照完成
     * （M0 取证 evidence §2.5）；参数校验失败抛固定安全 400
     * （code=VALIDATION_FAILED，detail 不含查询词/rejectedValue）。</p>
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeArticlePage listKnowledgeArticles(String status, String keyword,
                                                      String category, String offsetParam,
                                                      String limitParam) {
        TenantContext ctx = requireContext();
        long offset = parseOffset(offsetParam);
        int limit = parseLimit(limitParam);
        String validatedStatus = validateStatus(status);
        String validatedCategory = validateCategory(category);
        String normalizedKeyword = normalizeKeyword(keyword);

        long total = repository.countArticles(ctx.tenantId(), ctx.communityId(),
                validatedStatus, normalizedKeyword, validatedCategory);
        var items = repository.listArticles(ctx.tenantId(), ctx.communityId(),
                        validatedStatus, normalizedKeyword, validatedCategory, offset, limit)
                .stream()
                .map(this::toResponse)
                .toList();
        return new KnowledgeArticlePage(offset, limit, total, items);
    }

    // ---------- 知识列表参数校验（契约 listKnowledgeArticles，失败一律固定安全 400） ----------

    /** offset 缺省 0；非整数、负值或溢出为 400（契约 int64 边界按 Java long）。 */
    private long parseOffset(String raw) {
        if (raw == null) {
            return 0L;
        }
        try {
            long value = Long.parseLong(raw);
            if (value < 0) {
                throw validationFailed();
            }
            return value;
        } catch (NumberFormatException ex) {
            throw validationFailed();
        }
    }

    /** limit 缺省 20；整数 1～100 之外（含 0/负数/超限/非整数/溢出）为 400。 */
    private int parseLimit(String raw) {
        if (raw == null) {
            return 20;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value < 1 || value > 100) {
                throw validationFailed();
            }
            return value;
        } catch (NumberFormatException ex) {
            throw validationFailed();
        }
    }

    /** status 缺省返回 null（Repository 默认 DRAFT/PUBLISHED）；显式空串/枚举外值 400。 */
    private String validateStatus(String raw) {
        if (raw == null) {
            return null;
        }
        if (STATUS_DRAFT.equals(raw) || STATUS_PUBLISHED.equals(raw) || STATUS_DISABLED.equals(raw)) {
            return raw;
        }
        throw validationFailed();
    }

    /** category 不 trim、保留大小写与首尾字符；显式空串按空串精确匹配；超 64 字符 400。 */
    private String validateCategory(String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.length() > 64) {
            throw validationFailed();
        }
        return raw;
    }

    /** keyword trim 后纯空白等同未提供（返回 null）；有效值返回 trim 结果。 */
    private String normalizeKeyword(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private BusinessException validationFailed() {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                "知识列表查询参数无效");
    }

    // ---------- 私有辅助 ----------

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    /** 事件与条目同事务写入（只追加，spec 假设 5）；version 记录触发事件时条目的 version（审计回溯）。 */
    private void insertEvent(TenantContext ctx, KnowledgeArticle article, String action, String fromStatus) {
        KnowledgeArticleEvent event = new KnowledgeArticleEvent();
        event.setId(UUID.randomUUID());
        event.setTenantId(ctx.tenantId());
        event.setCommunityId(ctx.communityId());
        event.setArticleId(article.getId());
        event.setAction(action);
        event.setFromStatus(fromStatus);
        event.setToStatus(article.getStatus());
        event.setOperatedBy(ctx.operatorId());
        event.setVersion(article.getVersion() == null ? null : article.getVersion().intValue());
        event.setOccurredAt(Instant.now());
        eventMapper.insert(event);
    }

    private KnowledgeArticleResponse toResponse(KnowledgeArticle article) {
        return new KnowledgeArticleResponse(
                article.getId(),
                article.getTitle(),
                article.getContent(),
                article.getCategory(),
                article.getStatus(),
                article.getVersion(),
                article.getPublishedAt(),
                article.getPublishedBy(),
                article.getCreatedAt());
    }

    private String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}