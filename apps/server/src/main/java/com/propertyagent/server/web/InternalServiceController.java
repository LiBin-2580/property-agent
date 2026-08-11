package com.propertyagent.server.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 内部服务端点骨架。
 *
 * <p>{@code /internal/healthz} 供 Agent Runtime 等内部服务做连通验证，
 * 由 {@code HmacServiceAuthFilter} 强制 serviceAuth 验签（ADR-013）。</p>
 */
@RestController
@RequestMapping("/internal")
public class InternalServiceController {

    @GetMapping("/healthz")
    public Map<String, String> healthz() {
        return Map.of(
                "service", "property-agent-server",
                "status", "ok"
        );
    }
}
