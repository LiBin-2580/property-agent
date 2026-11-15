package com.propertyagent.server.collection.controller;

import com.propertyagent.server.collection.application.CollectionStrategyService;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.shared.TenantContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 催缴策略查看与配置（15.c/29，FR-COL-016）。
 *
 * <p>查看 ROLE-001/003；修改仅 ROLE-003（SecurityConfig 门禁 + 服务端上下文校验）。</p>
 */
@RestController
@RequestMapping("/api/v1/collection-strategy")
public class CollectionStrategyController {

    private final CollectionStrategyService service;

    public CollectionStrategyController(CollectionStrategyService service) {
        this.service = service;
    }

    @GetMapping
    public CollectionDtos.CollectionStrategyResponse getStrategy() {
        return service.getEffective(TenantContext.current());
    }

    @PutMapping
    public CollectionDtos.CollectionStrategyResponse updateStrategy(
            @Valid @RequestBody CollectionDtos.CollectionStrategyUpdateRequest request,
            @RequestHeader("If-Match") String ifMatch) {
        return service.update(TenantContext.current(), request, ifMatch);
    }
}
