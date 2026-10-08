package com.propertyagent.server.property.controller;

import com.propertyagent.server.property.application.PropertyLedgerApplicationService;
import com.propertyagent.server.property.dto.BindingCreateRequest;
import com.propertyagent.server.property.dto.BindingResponse;
import com.propertyagent.server.property.dto.BindingTerminateRequest;
import com.propertyagent.server.property.dto.BindingUpdateRequest;
import com.propertyagent.server.property.dto.BuildingCreateRequest;
import com.propertyagent.server.property.dto.BuildingResponse;
import com.propertyagent.server.property.dto.BuildingUpdateRequest;
import com.propertyagent.server.property.dto.CommunityLastEditResponse;
import com.propertyagent.server.property.dto.CommunityResponse;
import com.propertyagent.server.property.dto.CommunityUpdateRequest;
import com.propertyagent.server.property.dto.OwnerContactCreateRequest;
import com.propertyagent.server.property.dto.OwnerContactPage;
import com.propertyagent.server.property.dto.OwnerContactResponse;
import com.propertyagent.server.property.dto.OwnerContactUpdateRequest;
import com.propertyagent.server.property.dto.UnitCreateRequest;
import com.propertyagent.server.property.dto.UnitPage;
import com.propertyagent.server.property.dto.UnitResponse;
import com.propertyagent.server.property.dto.UnitUpdateRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * 台账端点（契约 tag：community）。
 *
 * <p>只做协议适配（编码约定 §2.3），业务与事务在 Application Service 内；
 * 统一前缀 /api/v1（契约 servers.url）；路由角色门禁见 SecurityConfig
 * （getCommunity 全员，其余按契约 x-roles，ROLE-004 负向 403，假设 5）。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class PropertyLedgerController {

    private final PropertyLedgerApplicationService applicationService;

    public PropertyLedgerController(PropertyLedgerApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping("/community")
    public CommunityResponse getCommunity() {
        return applicationService.getCommunity();
    }

    @PutMapping("/community")
    public CommunityResponse updateCommunity(@Valid @RequestBody CommunityUpdateRequest request) {
        return applicationService.updateCommunity(request);
    }

    /** 台账最近编辑时间（契约 getCommunityLastEdit，ROLE-001/002；FR-ADM-013）。 */
    @GetMapping("/community/last-edit")
    public CommunityLastEditResponse getCommunityLastEdit() {
        return applicationService.getCommunityLastEdit();
    }

    @GetMapping("/buildings")
    public List<BuildingResponse> listBuildings() {
        return applicationService.listBuildings();
    }

    @PostMapping("/buildings")
    @ResponseStatus(HttpStatus.CREATED)
    public BuildingResponse createBuilding(@Valid @RequestBody BuildingCreateRequest request) {
        return applicationService.createBuilding(request);
    }

    @PutMapping("/buildings/{buildingId}")
    public BuildingResponse updateBuilding(@PathVariable UUID buildingId,
                                           @Valid @RequestBody BuildingUpdateRequest request) {
        return applicationService.updateBuilding(buildingId, request);
    }

    @GetMapping("/units")
    public UnitPage listUnits(
            @RequestParam(required = false) UUID buildingId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return applicationService.listUnits(buildingId, keyword, offset, limit);
    }

    @PostMapping("/units")
    @ResponseStatus(HttpStatus.CREATED)
    public UnitResponse createUnit(@Valid @RequestBody UnitCreateRequest request) {
        return applicationService.createUnit(request);
    }

    @PutMapping("/units/{unitId}")
    public UnitResponse updateUnit(@PathVariable UUID unitId,
                                   @Valid @RequestBody UnitUpdateRequest request) {
        return applicationService.updateUnit(unitId, request);
    }

    @GetMapping("/owner-contacts")
    public OwnerContactPage listOwnerContacts(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return applicationService.listOwnerContacts(keyword, offset, limit);
    }

    @PostMapping("/owner-contacts")
    @ResponseStatus(HttpStatus.CREATED)
    public OwnerContactResponse createOwnerContact(@Valid @RequestBody OwnerContactCreateRequest request) {
        return applicationService.createOwnerContact(request);
    }

    @PutMapping("/owner-contacts/{contactId}")
    public OwnerContactResponse updateOwnerContact(@PathVariable UUID contactId,
                                                   @Valid @RequestBody OwnerContactUpdateRequest request) {
        return applicationService.updateOwnerContact(contactId, request);
    }

    @GetMapping("/units/{unitId}/bindings")
    public List<BindingResponse> listUnitBindings(@PathVariable UUID unitId) {
        return applicationService.listUnitBindings(unitId);
    }

    @PostMapping("/units/{unitId}/bindings")
    @ResponseStatus(HttpStatus.CREATED)
    public BindingResponse createBinding(@PathVariable UUID unitId,
                                         @Valid @RequestBody BindingCreateRequest request) {
        return applicationService.createBinding(unitId, request);
    }

    @PutMapping("/bindings/{bindingId}")
    public BindingResponse updateBinding(@PathVariable UUID bindingId,
                                         @Valid @RequestBody BindingUpdateRequest request) {
        return applicationService.updateBinding(bindingId, request);
    }

    @PostMapping("/bindings/{bindingId}/terminate")
    public BindingResponse terminateBinding(@PathVariable UUID bindingId,
                                            @Valid @RequestBody BindingTerminateRequest request) {
        return applicationService.terminateBinding(bindingId, request);
    }
}