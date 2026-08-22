package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.WorkItemService;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * 工单服务实现（M4-2 阶段空实现，M4-3 实现持久化）。
 */
@Service
public class WorkItemServiceImpl implements WorkItemService {

    @Override
    public UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                               UUID objectId, String summary, UUID assignedToId) {
        // TODO: M4-3 实现实际持久化（表 V13 + 持久化）
        return UUID.randomUUID();
    }
}
