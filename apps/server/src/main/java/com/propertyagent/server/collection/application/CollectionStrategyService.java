package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionStrategyRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 催缴策略节点参数服务（15.c/29，FR-COL-016）。
 *
 * <p>community 级单行配置：仅覆盖既有 1/7/15/30 天固定节点，每节点启用/停用与渠道
 * （V1 仅 OWNER_WEB）。无配置行按代码内置默认（全节点启用）运行；配置修改即时生效，
 * 与 COLLECTION_STRATEGY_UPDATED 审计同事务提交；不做版本历史、不走审批。</p>
 */
@Service
public class CollectionStrategyService {

    public static final String SOURCE_SYSTEM_DEFAULT = "SYSTEM_DEFAULT";
    public static final String SOURCE_CUSTOM = "CUSTOM";
    private static final String CHANNEL_OWNER_WEB = "OWNER_WEB";
    private static final Set<Integer> STAGES = Set.of(1, 7, 15, 30);

    private final CollectionStrategyRepository repository;
    private final AuditEventService audits;
    private final ObjectMapper mapper;

    public CollectionStrategyService(CollectionStrategyRepository repository, AuditEventService audits,
                                     ObjectMapper mapper) {
        this.repository = repository;
        this.audits = audits;
        this.mapper = mapper;
    }

    /** 当前小区有效策略；无配置行返回 SYSTEM_DEFAULT（四节点全启用，version=0）。 */
    @Transactional(readOnly = true)
    public CollectionDtos.CollectionStrategyResponse getEffective(TenantContext ctx) {
        requireContext(ctx);
        repository.configureScope(ctx);
        return repository.find(ctx.tenantId(), ctx.communityId())
                .<CollectionDtos.CollectionStrategyResponse>map(this::customResponse)
                .orElseGet(this::defaultResponse);
    }

    /**
     * 停用节点门禁：每日扫描与人工批量在每个节点触达前调用。
     * 无配置行或未知节点一律视为启用（只约束已定义节点）。
     */
    public boolean isEnabled(UUID tenantId, UUID communityId, int stage) {
        // 调用方事务内显式设置 RLS 上下文（is_local），消除对调用方已设上下文的隐式依赖
        repository.configureScope(new TenantContext(tenantId, communityId, null));
        return repository.find(tenantId, communityId)
                .map(row -> nodeEnabled(parseNodes(row.nodesJson()), stage))
                .orElse(true);
    }

    @Transactional
    public CollectionDtos.CollectionStrategyResponse update(TenantContext ctx,
                                                            CollectionDtos.CollectionStrategyUpdateRequest request,
                                                            String ifMatch) {
        requireContext(ctx);
        repository.configureScope(ctx);
        if (request == null || request.nodes() == null) {
            throw bad("INVALID_NODES", "节点配置必填");
        }
        validateNodes(request.nodes());
        long expectedVersion = parseVersion(ifMatch);
        var existing = repository.find(ctx.tenantId(), ctx.communityId());
        Instant now = Instant.now();
        String nodesJson = nodesJson(request.nodes());
        Map<Integer, Boolean> previous = existing
                .map(row -> parseNodes(row.nodesJson()))
                .orElse(defaultNodes());
        UUID strategyId;
        if (existing.isEmpty()) {
            if (expectedVersion != 0) {
                throw conflict("VERSION_CONFLICT", "策略配置已被其他操作更新");
            }
            strategyId = UUID.randomUUID();
            // 首行即 version=1：If-Match "0" 专指「无配置行」的首次创建，此后不再复用
            repository.insert(new CollectionStrategyRepository.StrategyRow(strategyId,
                    ctx.tenantId(), ctx.communityId(), nodesJson, 1L,
                    ctx.operatorId(), now, ctx.operatorId(), now));
        } else {
            if (existing.get().version() != expectedVersion) {
                throw conflict("VERSION_CONFLICT", "策略配置已被其他操作更新");
            }
            strategyId = existing.get().id();
            if (repository.update(new CollectionStrategyRepository.StrategyRow(strategyId,
                    ctx.tenantId(), ctx.communityId(), nodesJson, existing.get().version(),
                    existing.get().createdBy(), existing.get().createdAt(), ctx.operatorId(), now)) != 1) {
                throw conflict("VERSION_CONFLICT", "策略配置已被其他操作更新");
            }
        }
        String fromSource = existing.isEmpty() ? SOURCE_SYSTEM_DEFAULT : SOURCE_CUSTOM;
        audits.append(updateAuditEvent(ctx, strategyId, fromSource, previous, parseNodes(nodesJson)));
        var saved = repository.find(ctx.tenantId(), ctx.communityId()).orElseThrow();
        return customResponse(saved);
    }

    private Map<Integer, Boolean> parseNodes(String nodesJson) {
        try {
            JsonNode tree = mapper.readTree(nodesJson);
            Map<Integer, Boolean> result = new LinkedHashMap<>();
            // 仅提取 enabled 布尔值；未知键在 update 时已被校验拦截，历史行兜底为默认启用
            for (int stage : STAGES) {
                JsonNode node = tree.get(String.valueOf(stage));
                result.put(stage, node == null || node.path("enabled").asBoolean(true));
            }
            return result;
        } catch (Exception ex) {
            throw new IllegalStateException("催缴策略配置反序列化失败", ex);
        }
    }

    private Map<Integer, Boolean> defaultNodes() {
        Map<Integer, Boolean> nodes = new LinkedHashMap<>();
        for (int stage : STAGES) {
            nodes.put(stage, true);
        }
        return nodes;
    }

    private boolean nodeEnabled(Map<Integer, Boolean> nodes, int stage) {
        return nodes.getOrDefault(stage, true);
    }

    private void validateNodes(Map<String, CollectionDtos.CollectionStrategyNode> nodes) {
        for (int stage : STAGES) {
            CollectionDtos.CollectionStrategyNode node = nodes.get(String.valueOf(stage));
            if (node == null) {
                throw bad("INVALID_NODES", "缺少节点 " + stage + " 的配置");
            }
            if (node.enabled() == null) {
                throw bad("INVALID_NODES", "节点 " + stage + " 的 enabled 必填");
            }
            if (!CHANNEL_OWNER_WEB.equals(node.channel())) {
                throw bad("INVALID_CHANNEL", "节点 " + stage + " 的触达渠道必须为 OWNER_WEB");
            }
        }
        if (nodes.size() != STAGES.size()) {
            throw bad("INVALID_NODES", "节点键仅允许 1、7、15、30");
        }
    }

    private String nodesJson(Map<String, CollectionDtos.CollectionStrategyNode> nodes) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (int stage : new int[] {1, 7, 15, 30}) {
            CollectionDtos.CollectionStrategyNode node = nodes.get(String.valueOf(stage));
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(stage).append("\":{\"enabled\":").append(node.enabled())
                    .append(",\"channel\":\"").append(node.channel()).append("\"}");
        }
        return sb.append('}').toString();
    }

    private OperationsEvent updateAuditEvent(TenantContext ctx, UUID strategyId, String fromSource,
                                             Map<Integer, Boolean> previous, Map<Integer, Boolean> current) {
        StringBuilder changed = new StringBuilder();
        for (int stage : new int[] {1, 7, 15, 30}) {
            boolean before = previous.getOrDefault(stage, true);
            boolean after = current.getOrDefault(stage, true);
            if (before != after) {
                if (!changed.isEmpty()) {
                    changed.append(',');
                }
                changed.append(stage).append(':').append(after ? "enabled" : "disabled");
            }
        }
        Map<String, Object> auditContext = new LinkedHashMap<>();
        auditContext.put("changedNodes", changed.toString());
        auditContext.put("source", SOURCE_CUSTOM);
        return new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), Instant.now(),
                AuditEvent.DOMAIN_COLLECTION, AuditEventService.ACTOR_STAFF, ctx.operatorId(), null, null,
                "COLLECTION_STRATEGY_UPDATED", null, "collection_strategy", strategyId,
                fromSource, SOURCE_CUSTOM, AuditEvent.RESULT_SUCCESS, null, null, auditContext);
    }

    private CollectionDtos.CollectionStrategyResponse defaultResponse() {
        Map<String, CollectionDtos.CollectionStrategyNode> nodes = new LinkedHashMap<>();
        for (int stage : new int[] {1, 7, 15, 30}) {
            nodes.put(String.valueOf(stage), new CollectionDtos.CollectionStrategyNode(true, CHANNEL_OWNER_WEB));
        }
        return new CollectionDtos.CollectionStrategyResponse(nodes, SOURCE_SYSTEM_DEFAULT, "0", null);
    }

    private CollectionDtos.CollectionStrategyResponse customResponse(CollectionStrategyRepository.StrategyRow row) {
        Map<String, CollectionDtos.CollectionStrategyNode> nodes = new LinkedHashMap<>();
        for (int stage : new int[] {1, 7, 15, 30}) {
            nodes.put(String.valueOf(stage), nodeFromJson(row.nodesJson(), stage));
        }
        return new CollectionDtos.CollectionStrategyResponse(nodes, SOURCE_CUSTOM,
                String.valueOf(row.version()), row.updatedAt());
    }

    private CollectionDtos.CollectionStrategyNode nodeFromJson(String nodesJson, int stage) {
        try {
            JsonNode tree = mapper.readTree(nodesJson);
            JsonNode node = tree.get(String.valueOf(stage));
            if (node == null) {
                return new CollectionDtos.CollectionStrategyNode(true, CHANNEL_OWNER_WEB);
            }
            return new CollectionDtos.CollectionStrategyNode(node.path("enabled").asBoolean(true),
                    node.path("channel").asText(CHANNEL_OWNER_WEB));
        } catch (Exception ex) {
            throw new IllegalStateException("催缴策略配置反序列化失败", ex);
        }
    }

    private long parseVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw bad("INVALID_VERSION", "If-Match 必填");
        }
        String value = ifMatch.replace("W/", "").replace("\"", "").trim();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw bad("INVALID_VERSION", "If-Match 版本格式无效");
        }
    }

    private BusinessException bad(String code, String message) {
        return new BusinessException(code, HttpStatus.BAD_REQUEST, message);
    }

    private static void requireContext(TenantContext ctx) {
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(code, HttpStatus.CONFLICT, message);
    }
}
