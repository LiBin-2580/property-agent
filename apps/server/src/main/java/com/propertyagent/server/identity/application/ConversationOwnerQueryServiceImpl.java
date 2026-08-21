package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.ConversationOwnerQueryService;
import com.propertyagent.server.identity.repository.OwnerAccountMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * {@link ConversationOwnerQueryService} 实现（依赖倒置：契约在 identity.api，
 * 实现留在 identity 内部，customerservice 只依赖命名空间接口）。
 */
@Service
public class ConversationOwnerQueryServiceImpl implements ConversationOwnerQueryService {

    private final OwnerAccountMapper accountMapper;

    public ConversationOwnerQueryServiceImpl(OwnerAccountMapper accountMapper) {
        this.accountMapper = accountMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findOwnerAccountIdsByContactNameKeyword(UUID tenantId, String keyword) {
        return accountMapper.selectAccountIdsByContactNameKeyword(tenantId, escapeLike(keyword));
    }

    /** LIKE 模式转义：\\ % _ 前缀反斜杠，配合 SQL ESCAPE '\\' 使用（与 customerservice 同规则）。 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}