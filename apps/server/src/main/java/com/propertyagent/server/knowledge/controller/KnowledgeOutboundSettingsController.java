package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeOutboundSettingsApplicationService;
import com.propertyagent.server.knowledge.dto.KnowledgeOutboundSettingsResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeOutboundSettingsUpdateRequest;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 小区级知识外发安全开关端点（契约 tag：knowledge，P018）。
 *
 * <p>仅 ROLE-001 读写；路由门禁见 SecurityConfig，服务内再按库内活角色复核。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class KnowledgeOutboundSettingsController {

    private final KnowledgeOutboundSettingsApplicationService settings;

    public KnowledgeOutboundSettingsController(KnowledgeOutboundSettingsApplicationService settings) {
        this.settings = settings;
    }

    @GetMapping("/knowledge/outbound-settings")
    public KnowledgeOutboundSettingsResponse getKnowledgeOutboundSettings() {
        return settings.getSettings();
    }

    @PutMapping("/knowledge/outbound-settings")
    public KnowledgeOutboundSettingsResponse updateKnowledgeOutboundSettings(
            @Valid @RequestBody KnowledgeOutboundSettingsUpdateRequest request) {
        return settings.updateSettings(request);
    }
}
