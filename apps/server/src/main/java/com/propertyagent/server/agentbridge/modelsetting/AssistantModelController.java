package com.propertyagent.server.agentbridge.modelsetting;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.RequestScopeGuard;
import com.propertyagent.server.shared.TenantContext;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff-assistant")
public class AssistantModelController {
    private static final String SETTING = "/admin/model-setting";
    private static final String EXPECTED_SESSION = "X-Expected-Staff-Session";
    private final AssistantModelService service;

    public AssistantModelController(AssistantModelService service) {
        this.service = service;
    }

    @GetMapping(SETTING)
    public ResponseEntity<AssistantModelService.Setting> getSetting(
            HttpServletRequest request,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expectedScope) {
        checkScope(expectedScope);
        var scope = scope();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.setting(scope, sessionContext(request, scope)));
    }

    @PutMapping(SETTING)
    public ResponseEntity<AssistantModelService.Saved> save(
            HttpServletRequest request,
            @RequestHeader(EXPECTED_SESSION) String expectedSession,
            @RequestHeader("X-Expected-Model-Revision") String revision,
            @RequestBody AssistantModelCommand command) {
        var scope = scope();
        matchSession(request, scope, expectedSession);
        long expected = revision(revision);
        var fields = command.fields();
        boolean hasProof = fields != null && fields.has("verifiedTurnId");
        var model = text(fields, "modelId", hasProof ? 2 : 1);
        UUID proof = hasProof ? uuid(text(fields, "verifiedTurnId", 2)) : null;
        if (!AssistantModelCatalog.MODEL.matcher(model).matches()) throw invalid();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.save(scope, expected, model, proof));
    }

    @PostMapping("/turns")
    public ResponseEntity<AssistantModelService.Turn> accept(
            HttpServletRequest request,
            @RequestHeader(EXPECTED_SESSION) String expectedSession,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(name = "X-Expected-Model-Revision", required = false) String version,
            @RequestBody AssistantModelCommand command) {
        var scope = scope();
        matchSession(request, scope, expectedSession);
        var fields = command.fields();
        boolean candidate =
                fields != null && "CANDIDATE_CHECK".equals(fields.path("purpose").asString(""));
        if (!candidate && !"MODEL_CHECK".equals(text(fields, "purpose", 1))) throw invalid();
        String model = candidate ? text(fields, "modelId", 2) : null;
        if (candidate && !AssistantModelCatalog.MODEL.matcher(model).matches()) throw invalid();
        Long expected = candidate ? revision(version) : null;
        return ResponseEntity.accepted()
                .cacheControl(CacheControl.noStore())
                .body(service.diagnostic(scope, uuid(key), model, expected));
    }

    @GetMapping("/turns/{turnId}")
    public ResponseEntity<AssistantModelService.Turn> get(
            @PathVariable UUID turnId,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expectedScope) {
        checkScope(expectedScope);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.get(scope(), turnId));
    }

    @GetMapping("/turn-receipts/{requestKey}")
    public ResponseEntity<AssistantModelService.Receipt> findAssistantModelTurnReceipt(
            @PathVariable UUID requestKey,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false)
                    String expectedScope) {
        checkScope(expectedScope);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.diagnosticReceipt(scope(), requestKey));
    }

    private static long revision(String revision) {
        if (revision == null || !revision.matches("[1-9][0-9]{0,15}")) throw invalid();
        long value = Long.parseLong(revision);
        if (value > 9007199254740991L) throw invalid();
        return value;
    }

    static void checkScope(String expected) {
        RequestScopeGuard.requireMatch(expected, "ASSISTANT_SESSION_CHANGED", "当前会话与页面不符");
    }

    static UUID uuid(String raw) {
        try {
            UUID parsed = UUID.fromString(raw);
            if (!parsed.toString().equalsIgnoreCase(raw)) throw invalid();
            return parsed;
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static String text(JsonNode input, String key, int size) {
        if (input == null
                || !input.isObject()
                || input.size() != size
                || !input.path(key).isTextual()) throw invalid();
        return input.get(key).asString();
    }

    private static BusinessException invalid() {
        return new BusinessException(
                "VALIDATION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY, "请求参数不符合模型助手契约");
    }

    static TenantContext scope() {
        var scope = TenantContext.current();
        if (scope == null
                || scope.operatorId() == null
                || scope.communityId() == null
                || scope.tenantId() == null) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号没有工作人员身份");
        }
        return scope;
    }

    static String sessionContext(HttpServletRequest request, TenantContext scope) {
        var session = request.getSession(false);
        if (session == null)
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "管理会话已失效");
        String value =
                "p017-session-v1/"
                        + session.getId()
                        + "/"
                        + scope.tenantId()
                        + "/"
                        + scope.communityId()
                        + "/"
                        + scope.operatorId();
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void matchSession(HttpServletRequest request, TenantContext scope, String expected) {
        if (!sessionContext(request, scope).equals(expected))
            throw new BusinessException(
                    "ASSISTANT_SESSION_CHANGED", HttpStatus.FORBIDDEN, "管理会话已变更，请重新读取当前设置");
    }
}
