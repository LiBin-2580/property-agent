package com.propertyagent.server.property.application;

import com.propertyagent.server.property.api.StaffConversationPropertyEligibilityPort;
import com.propertyagent.server.property.repository.PropertyBindingMapper;
import com.propertyagent.server.property.repository.PropertyUnitMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/** 23.b 房屋绑定资格端口实现；依次锁 PropertyUnit 与有效绑定。 */
@Service
public class StaffConversationPropertyEligibilityService implements StaffConversationPropertyEligibilityPort {

    private final PropertyUnitMapper propertyUnitMapper;
    private final PropertyBindingMapper propertyBindingMapper;

    public StaffConversationPropertyEligibilityService(PropertyUnitMapper propertyUnitMapper,
                                                       PropertyBindingMapper propertyBindingMapper) {
        this.propertyUnitMapper = propertyUnitMapper;
        this.propertyBindingMapper = propertyBindingMapper;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockCurrentOwnerBinding(UUID tenantId, UUID communityId, UUID ownerAccountId, UUID unitId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("客服会话房屋资格检查必须加入调用方事务");
        }
        if (propertyUnitMapper.lockForStaffConversation(tenantId, communityId, unitId) == null) {
            return false;
        }
        return propertyBindingMapper.lockCurrentOwnerBindingForStaffConversation(
                tenantId, communityId, ownerAccountId, unitId) != null;
    }
}
