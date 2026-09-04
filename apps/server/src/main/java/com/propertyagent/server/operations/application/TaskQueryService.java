package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.TaskQueryPort;
import com.propertyagent.server.operations.api.TaskSnapshot;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 统一任务查询服务（M8-4c）。
 *
 * <p>通过 TaskQueryPort SPI 路由到正确的来源模块查询。
 * operations 不直查来源表。</p>
 */
@Service
public class TaskQueryService {

    private final Map<String, TaskQueryPort> ports;

    public TaskQueryService(List<TaskQueryPort> portList) {
        this.ports = portList.stream()
                .collect(Collectors.toMap(TaskQueryPort::sourceType, Function.identity()));
    }

    /**
     * 查询任务详情（按来源类型路由）。
     *
     * @param taskId 任务 ID（同时作为来源 ID 查询所有端口）
     * @return 脱敏快照
     * @throws BusinessException 不存在或跨 Tenant → 404
     */
    @Transactional(readOnly = true)
    public TaskSnapshot getTask(UUID taskId) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new IllegalStateException("TenantContext not available");
        }

        // 尝试所有端口（不知道来源类型时遍历）
        for (TaskQueryPort port : ports.values()) {
            java.util.Optional<TaskSnapshot> snapshot = port.findById(
                    ctx.tenantId(), ctx.communityId(), taskId);
            if (snapshot.isPresent()) {
                return snapshot.get();
            }
        }

        throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                "任务不存在或不属于当前 Tenant");
    }

    /**
     * 按指定来源类型查询任务详情。
     */
    @Transactional(readOnly = true)
    public TaskSnapshot getTask(UUID taskId, String sourceType) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new IllegalStateException("TenantContext not available");
        }

        TaskQueryPort port = ports.get(sourceType);
        if (port == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                    "未知的来源类型: " + sourceType);
        }

        return port.findById(ctx.tenantId(), ctx.communityId(), taskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "任务不存在或不属于当前 Tenant"));
    }
}
