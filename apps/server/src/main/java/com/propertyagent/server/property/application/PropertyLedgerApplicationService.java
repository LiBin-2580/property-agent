package com.propertyagent.server.property.application;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.property.api.PropertyLedgerBriefs;
import com.propertyagent.server.property.api.PropertyLedgerImportService;
import com.propertyagent.server.property.api.PropertyLedgerQueryService;
import com.propertyagent.server.property.domain.Building;
import com.propertyagent.server.property.domain.Community;
import com.propertyagent.server.property.domain.OwnerContact;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import com.propertyagent.server.property.domain.PropertyUnit;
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
import com.propertyagent.server.property.repository.PropertyLedgerRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 台账应用服务（P003-M2-2：契约 tag community 的 15 个台账操作）。
 *
 * <p>事务与领域规则全部在本层（编码约定 §2.2）：责任人唯一（INV-003，切换同事务结束
 * 原责任人并保留历史）、房屋编号/楼栋名/编码/联系人手机号唯一预检 + 数据库约束兜底
 * （System Design §9.3，唯一冲突转 409）、时态历史（失效代替删除，Domain Model §8）、
 * 乐观锁（unit/contact/binding 带 version，契约字段）。owner_account 信息经 identity
 * 公开服务获取（System Design §5.2 规则 1，假设 2），property 不直查该表。</p>
 */
@Service
public class PropertyLedgerApplicationService
        implements PropertyLedgerQueryService, PropertyLedgerImportService {

    private static final Logger log = LoggerFactory.getLogger(PropertyLedgerApplicationService.class);

    private final PropertyLedgerRepository repository;
    private final OwnerAccountQueryService ownerAccountService;

    public PropertyLedgerApplicationService(PropertyLedgerRepository repository,
                                            OwnerAccountQueryService ownerAccountService) {
        this.repository = repository;
        this.ownerAccountService = ownerAccountService;
    }

    // ---------- Community ----------

    /** 当前 Tenant 的 Community 信息（契约 getCommunity，ROLE-001~004）。 */
    @Transactional(readOnly = true)
    public CommunityResponse getCommunity() {
        TenantContext ctx = requireContext();
        return repository.findCommunityById(ctx.tenantId(), ctx.communityId())
                .map(c -> new CommunityResponse(c.getId(), c.getName(), c.getAddress()))
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "小区不存在"));
    }

    /**
     * 台账最近编辑时间（契约 getCommunityLastEdit，ROLE-001/002，FR-ADM-013/AC-052）。
     *
     * <p>聚合可信范围内 Community/Building/PropertyUnit 的 `updatedAt` 最大值；
     * 范围只取可信 TenantContext，不接受客户端参数。community 记录缺失属于
     * 数据完整性事故（V3 种子保证存在，理论不可达），按契约以 500 服务失败返回，
     * 不伪造时间值。</p>
     */
    @Transactional(readOnly = true)
    public CommunityLastEditResponse getCommunityLastEdit() {
        TenantContext ctx = requireContext();
        Instant lastEditedAt = repository.findLastLedgerEdit(ctx.tenantId(), ctx.communityId());
        if (lastEditedAt == null) {
            throw new BusinessException("LEDGER_UNAVAILABLE", HttpStatus.INTERNAL_SERVER_ERROR,
                    "台账最近编辑时间暂不可用");
        }
        return new CommunityLastEditResponse(lastEditedAt);
    }

    /** 更新 Community 基础信息（契约 updateCommunity，ROLE-001）；同值提交为 no-op，不刷新 updatedAt（FR-ADM-013）。 */
    @Transactional
    public CommunityResponse updateCommunity(CommunityUpdateRequest request) {
        TenantContext ctx = requireContext();
        Community community = repository.findCommunityById(ctx.tenantId(), ctx.communityId())
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "小区不存在"));
        boolean changed = !Objects.equals(community.getName(), request.name())
                || !Objects.equals(community.getAddress(), request.address());
        if (!changed) {
            log.info("更新小区信息（无变化，跳过写入） operatorId={} communityId={}",
                    ctx.operatorId(), community.getId());
            return new CommunityResponse(community.getId(), community.getName(), community.getAddress());
        }
        community.setName(request.name());
        community.setAddress(request.address());
        community.setUpdatedAt(Instant.now());
        repository.updateCommunity(community);
        log.info("更新小区信息 operatorId={} communityId={}", ctx.operatorId(), community.getId());
        return new CommunityResponse(community.getId(), community.getName(), community.getAddress());
    }

    // ---------- 楼栋 ----------

    /** 楼栋列表（契约 listBuildings，ROLE-001/002/003，不分页数组）。 */
    @Transactional(readOnly = true)
    public List<BuildingResponse> listBuildings() {
        TenantContext ctx = requireContext();
        return repository.listBuildings(ctx.tenantId()).stream()
                .map(b -> new BuildingResponse(b.getId(), b.getName(), b.getCode()))
                .toList();
    }

    /** 新建楼栋（契约 createBuilding，ROLE-001；名称/编码 Community 内唯一）。 */
    @Transactional
    public BuildingResponse createBuilding(BuildingCreateRequest request) {
        TenantContext ctx = requireContext();
        if (repository.findBuildingByName(ctx.tenantId(), request.name()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "楼栋名称已存在");
        }
        if (repository.findBuildingByCode(ctx.tenantId(), request.code()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "楼栋编码已存在");
        }
        Building building = new Building();
        building.setId(UUID.randomUUID());
        building.setTenantId(ctx.tenantId());
        building.setCommunityId(ctx.communityId());
        building.setName(request.name());
        building.setCode(request.code());
        building.setCreatedBy(ctx.operatorId());
        building.setCreatedAt(Instant.now());
        building.setUpdatedBy(ctx.operatorId());
        building.setUpdatedAt(Instant.now());
        try {
            repository.insertBuilding(building);
        } catch (DuplicateKeyException e) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "楼栋名称或编码已存在");
        }
        log.info("创建楼栋 operatorId={} buildingId={} name={}", ctx.operatorId(), building.getId(), building.getName());
        return new BuildingResponse(building.getId(), building.getName(), building.getCode());
    }

    /** 更新楼栋（契约 updateBuilding，ROLE-001；无乐观锁，假设 8）；同值提交为 no-op，不刷新 updatedAt（FR-ADM-013）。 */
    @Transactional
    public BuildingResponse updateBuilding(UUID buildingId, BuildingUpdateRequest request) {
        TenantContext ctx = requireContext();
        Building building = repository.findBuildingById(ctx.tenantId(), buildingId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "楼栋不存在"));
        boolean changed = !Objects.equals(building.getName(), request.name())
                || !Objects.equals(building.getCode(), request.code());
        if (!changed) {
            // 同值提交：名称/编码未变，唯一性预检必然通过（排除自身），跳过预检与写入
            log.info("更新楼栋（无变化，跳过写入） operatorId={} buildingId={}", ctx.operatorId(), buildingId);
            return new BuildingResponse(building.getId(), building.getName(), building.getCode());
        }
        if (repository.findBuildingByName(ctx.tenantId(), request.name())
                .filter(b -> !b.getId().equals(buildingId)).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "楼栋名称已存在");
        }
        if (repository.findBuildingByCode(ctx.tenantId(), request.code())
                .filter(b -> !b.getId().equals(buildingId)).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "楼栋编码已存在");
        }
        building.setName(request.name());
        building.setCode(request.code());
        building.setUpdatedBy(ctx.operatorId());
        building.setUpdatedAt(Instant.now());
        repository.updateBuilding(building);
        log.info("更新楼栋 operatorId={} buildingId={} name={}", ctx.operatorId(), buildingId, building.getName());
        return new BuildingResponse(building.getId(), building.getName(), building.getCode());
    }

    // ---------- 房屋 ----------

    /** 房屋分页列表（契约 listUnits，ROLE-001/002/003，buildingId/keyword 筛选）。 */
    @Transactional(readOnly = true)
    public UnitPage listUnits(UUID buildingId, String keyword, long offset, int limit) {
        TenantContext ctx = requireContext();
        List<PropertyUnit> units = repository.listUnits(ctx.tenantId(), buildingId, keyword, offset, limit);
        long total = repository.countUnits(ctx.tenantId(), buildingId, keyword);
        Map<UUID, String> buildingNames = repository.listBuildings(ctx.tenantId()).stream()
                .collect(Collectors.toMap(Building::getId, Building::getName));
        List<UnitResponse> items = units.stream()
                .map(u -> toUnitResponse(u, buildingNames.get(u.getBuildingId())))
                .toList();
        return new UnitPage(offset, limit, total, items);
    }

    /** 新建房屋（契约 createUnit，ROLE-001；房屋编号 Community 内唯一）。 */
    @Transactional
    public UnitResponse createUnit(UnitCreateRequest request) {
        TenantContext ctx = requireContext();
        Building building = repository.findBuildingById(ctx.tenantId(), request.buildingId())
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "楼栋不存在"));
        if (repository.findUnitByName(ctx.tenantId(), request.name()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "房屋编号已存在");
        }
        PropertyUnit unit = new PropertyUnit();
        unit.setId(UUID.randomUUID());
        unit.setTenantId(ctx.tenantId());
        unit.setCommunityId(ctx.communityId());
        unit.setBuildingId(request.buildingId());
        unit.setName(request.name());
        unit.setArea(request.area());
        unit.setRemark(request.remark());
        unit.setVersion(0L);
        unit.setCreatedBy(ctx.operatorId());
        unit.setCreatedAt(Instant.now());
        unit.setUpdatedBy(ctx.operatorId());
        unit.setUpdatedAt(Instant.now());
        try {
            repository.insertUnit(unit);
        } catch (DuplicateKeyException e) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "房屋编号已存在");
        }
        log.info("创建房屋 operatorId={} unitId={} name={} buildingId={}",
                ctx.operatorId(), unit.getId(), unit.getName(), unit.getBuildingId());
        return toUnitResponse(unit, building.getName());
    }

    /**
     * 更新房屋（契约 updateUnit，ROLE-001；乐观锁冲突 409 VERSION_CONFLICT）。
     *
     * <p>no-op 语义（FR-ADM-013，04.b Spec）：同值提交不刷新 `updatedAt`/`updatedBy`，
     * 但仍执行携带读取版本条件的 UPDATE（实体仅携带 id 与 `@Version` 读取值，
     * MyBatis-Plus 乐观锁拦截器生成 `SET version = 读取值+1 WHERE version = 读取值`），
     * 保证并发检测与实际修改路径一致：读取后记录被并发修改时返回 409；
     * 完全跳过 UPDATE 会失去版本检测点，故不采用。实际变化路径行为不变。</p>
     */
    @Transactional
    public UnitResponse updateUnit(UUID unitId, UnitUpdateRequest request) {
        TenantContext ctx = requireContext();
        PropertyUnit unit = repository.findUnitById(ctx.tenantId(), unitId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "房屋不存在"));
        BigDecimal currentArea = unit.getArea();
        BigDecimal requestArea = request.area();
        boolean changed = !Objects.equals(unit.getName(), request.name())
                || (currentArea == null) != (requestArea == null)
                || (currentArea != null && currentArea.compareTo(requestArea) != 0)
                || !Objects.equals(unit.getRemark(), request.remark());
        if (!changed) {
            PropertyUnit noOpUpdate = new PropertyUnit();
            noOpUpdate.setId(unit.getId());
            noOpUpdate.setVersion(unit.getVersion());
            if (repository.updateUnit(noOpUpdate) == 0) {
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
            }
            // no-op 成功后数据库版本已由乐观锁拦截器递增（SET version = 读取值+1），
            // 响应必须携带库内新版本，避免客户端持有滞后版本
            unit.setVersion(unit.getVersion() + 1);
            log.info("更新房屋（无变化，仅推进版本） operatorId={} unitId={}", ctx.operatorId(), unitId);
            return toUnitResponse(unit, null);
        }
        if (repository.findUnitByName(ctx.tenantId(), request.name())
                .filter(u -> !u.getId().equals(unitId)).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "房屋编号已存在");
        }
        unit.setName(request.name());
        unit.setArea(request.area());
        unit.setRemark(request.remark());
        unit.setUpdatedBy(ctx.operatorId());
        unit.setUpdatedAt(Instant.now());
        if (repository.updateUnit(unit) == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        log.info("更新房屋 operatorId={} unitId={} name={}", ctx.operatorId(), unitId, unit.getName());
        return toUnitResponse(unit, null);
    }

    // ---------- 业主联系人 ----------

    /** 联系人分页列表（契约 listOwnerContacts，ROLE-001/002/003，keyword 姓名/手机号）。 */
    @Transactional(readOnly = true)
    public OwnerContactPage listOwnerContacts(String keyword, long offset, int limit) {
        TenantContext ctx = requireContext();
        List<OwnerContact> contacts = repository.listContacts(ctx.tenantId(), keyword, offset, limit);
        long total = repository.countContacts(ctx.tenantId(), keyword);
        List<OwnerContactResponse> items = contacts.stream()
                .map(c -> toContactResponse(ctx.tenantId(), c))
                .toList();
        return new OwnerContactPage(offset, limit, total, items);
    }

    /** 新建业主联系人（契约 createOwnerContact，ROLE-001/002；手机号 Tenant 内唯一）。 */
    @Transactional
    public OwnerContactResponse createOwnerContact(OwnerContactCreateRequest request) {
        TenantContext ctx = requireContext();
        if (repository.findContactByPhone(ctx.tenantId(), request.phone()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "手机号已存在");
        }
        List<UUID> unitIds = distinct(request.unitIds());
        Map<UUID, String> unitNames = repository.findUnitNames(ctx.tenantId(), unitIds);
        if (unitNames.size() != unitIds.size()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "包含不存在的房屋");
        }
        OwnerContact contact = new OwnerContact();
        contact.setId(UUID.randomUUID());
        contact.setTenantId(ctx.tenantId());
        contact.setCommunityId(ctx.communityId());
        contact.setName(request.name());
        contact.setPhone(request.phone());
        contact.setVersion(0L);
        contact.setCreatedBy(ctx.operatorId());
        contact.setCreatedAt(Instant.now());
        contact.setUpdatedBy(ctx.operatorId());
        contact.setUpdatedAt(Instant.now());
        try {
            repository.insertContact(contact);
        } catch (DuplicateKeyException e) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "手机号已存在");
        }
        if (!unitIds.isEmpty()) {
            repository.insertContactUnits(ctx.tenantId(), ctx.communityId(), contact.getId(), unitIds);
        }
        log.info("创建业主联系人 operatorId={} contactId={} name={} phone={} units={}",
                ctx.operatorId(), contact.getId(), contact.getName(), contact.getPhone(), unitIds);
        return toContactResponse(ctx.tenantId(), contact);
    }

    /** 更新业主联系人（契约 updateOwnerContact，ROLE-001/002/003；关联不随更新变更，假设 3）。 */
    @Transactional
    public OwnerContactResponse updateOwnerContact(UUID contactId, OwnerContactUpdateRequest request) {
        TenantContext ctx = requireContext();
        OwnerContact contact = repository.findContactById(ctx.tenantId(), contactId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主联系人不存在"));
        if (repository.findContactByPhone(ctx.tenantId(), request.phone())
                .filter(c -> !c.getId().equals(contactId)).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "手机号已存在");
        }
        contact.setName(request.name());
        contact.setPhone(request.phone());
        contact.setUpdatedBy(ctx.operatorId());
        contact.setUpdatedAt(Instant.now());
        if (repository.updateContact(contact) == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        log.info("更新业主联系人 operatorId={} contactId={} name={} phone={}",
                ctx.operatorId(), contactId, contact.getName(), contact.getPhone());
        return toContactResponse(ctx.tenantId(), contact);
    }

    // ---------- 房屋绑定 ----------

    /** 房屋绑定关系列表（契约 listUnitBindings，ROLE-001/002/003，有效 + 历史）。 */
    @Transactional(readOnly = true)
    public List<BindingResponse> listUnitBindings(UUID unitId) {
        TenantContext ctx = requireContext();
        if (repository.findUnitById(ctx.tenantId(), unitId).isEmpty()) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "房屋不存在");
        }
        List<PropertyOwnerBinding> bindings = repository.listBindingsByUnit(ctx.tenantId(), unitId);
        Map<UUID, OwnerAccountBrief> briefs = ownerAccountService.findBriefs(ctx.tenantId(),
                bindings.stream().map(PropertyOwnerBinding::getOwnerAccountId).toList());
        String unitName = repository.findUnitById(ctx.tenantId(), unitId)
                .map(PropertyUnit::getName).orElse(null);
        return bindings.stream()
                .map(b -> toBindingResponse(b, unitName, briefs.get(b.getOwnerAccountId())))
                .toList();
    }

    /** 绑定业主账号到房屋（契约 createBinding，ROLE-001/002；INV-003 责任人唯一）。 */
    @Transactional
    public BindingResponse createBinding(UUID unitId, BindingCreateRequest request) {
        TenantContext ctx = requireContext();
        if (repository.findUnitById(ctx.tenantId(), unitId).isEmpty()) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "房屋不存在");
        }
        OwnerAccountBrief brief = ownerAccountService.findBriefs(ctx.tenantId(), List.of(request.ownerAccountId()))
                .get(request.ownerAccountId());
        if (brief == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在");
        }
        PropertyOwnerBinding binding = new PropertyOwnerBinding();
        binding.setId(UUID.randomUUID());
        binding.setTenantId(ctx.tenantId());
        binding.setCommunityId(ctx.communityId());
        binding.setUnitId(unitId);
        binding.setOwnerAccountId(request.ownerAccountId());
        binding.setIsPrimaryPayer(request.isPrimaryPayer());
        binding.setEffectiveFrom(LocalDate.now());
        binding.setEffectiveTo(null);
        binding.setVersion(0L);
        binding.setCreatedBy(ctx.operatorId());
        binding.setCreatedAt(Instant.now());
        binding.setUpdatedBy(ctx.operatorId());
        binding.setUpdatedAt(Instant.now());
        if (Boolean.TRUE.equals(request.isPrimaryPayer())) {
            repository.endPrimaryPayer(ctx.tenantId(), unitId, LocalDate.now());
        }
        try {
            repository.insertBinding(binding);
        } catch (DuplicateKeyException e) {
            throw new BusinessException("PRIMARY_PAYER_CONFLICT", HttpStatus.CONFLICT,
                    "该房屋已存在有效的主要缴费责任人");
        }
        log.info("创建绑定 operatorId={} bindingId={} unitId={} ownerAccountId={} primary={}",
                ctx.operatorId(), binding.getId(), unitId, request.ownerAccountId(), request.isPrimaryPayer());
        String unitName = repository.findUnitById(ctx.tenantId(), unitId)
                .map(PropertyUnit::getName).orElse(null);
        return toBindingResponse(binding, unitName, brief);
    }

    /** 变更绑定（契约 updateBinding，ROLE-001/002；设置/取消主要缴费责任人，AC-028）。 */
    @Transactional
    public BindingResponse updateBinding(UUID bindingId, BindingUpdateRequest request) {
        TenantContext ctx = requireContext();
        PropertyOwnerBinding binding = repository.findBindingById(ctx.tenantId(), bindingId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "绑定关系不存在"));
        if (binding.getEffectiveTo() != null) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "已终止的绑定关系不可变更");
        }
        boolean current = Boolean.TRUE.equals(binding.getIsPrimaryPayer());
        if (Boolean.TRUE.equals(request.isPrimaryPayer())) {
            if (!current) {
                repository.endPrimaryPayer(ctx.tenantId(), binding.getUnitId(), LocalDate.now());
                binding.setIsPrimaryPayer(true);
                binding.setUpdatedBy(ctx.operatorId());
                binding.setUpdatedAt(Instant.now());
                if (repository.updateBinding(binding) == 0) {
                    throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
                }
            }
        } else if (current) {
            binding.setIsPrimaryPayer(false);
            binding.setUpdatedBy(ctx.operatorId());
            binding.setUpdatedAt(Instant.now());
            if (repository.updateBinding(binding) == 0) {
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
            }
        }
        log.info("更新绑定 operatorId={} bindingId={} primary={}",
                ctx.operatorId(), bindingId, request.isPrimaryPayer());
        OwnerAccountBrief brief = ownerAccountService.findBriefs(ctx.tenantId(),
                List.of(binding.getOwnerAccountId())).get(binding.getOwnerAccountId());
        String unitName = repository.findUnitById(ctx.tenantId(), binding.getUnitId())
                .map(PropertyUnit::getName).orElse(null);
        return toBindingResponse(binding, unitName, brief);
    }

    /** 结束绑定（契约 terminateBinding，ROLE-001/002；失效代替删除，重复终止幂等 200，假设 11）。 */
    @Transactional
    public BindingResponse terminateBinding(UUID bindingId, BindingTerminateRequest request) {
        TenantContext ctx = requireContext();
        PropertyOwnerBinding binding = repository.findBindingById(ctx.tenantId(), bindingId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "绑定关系不存在"));
        if (binding.getEffectiveTo() != null) {
            log.info("重复终止绑定（幂等） operatorId={} bindingId={}", ctx.operatorId(), bindingId);
            String unitName = repository.findUnitById(ctx.tenantId(), binding.getUnitId())
                    .map(PropertyUnit::getName).orElse(null);
            return toBindingResponse(binding, unitName,
                    ownerAccountService.findBriefs(ctx.tenantId(),
                            List.of(binding.getOwnerAccountId())).get(binding.getOwnerAccountId()));
        }
        if (request.effectiveTo().isBefore(binding.getEffectiveFrom())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "失效日期不得早于生效日期");
        }
        binding.setEffectiveTo(request.effectiveTo());
        binding.setTerminatedReason(request.reason());
        binding.setUpdatedBy(ctx.operatorId());
        binding.setUpdatedAt(Instant.now());
        if (repository.updateBinding(binding) == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        log.info("终止绑定 operatorId={} bindingId={} effectiveTo={}",
                ctx.operatorId(), bindingId, request.effectiveTo());
        OwnerAccountBrief brief = ownerAccountService.findBriefs(ctx.tenantId(),
                List.of(binding.getOwnerAccountId())).get(binding.getOwnerAccountId());
        String unitName = repository.findUnitById(ctx.tenantId(), binding.getUnitId())
                .map(PropertyUnit::getName).orElse(null);
        return toBindingResponse(binding, unitName, brief);
    }

    // ---------- 私有辅助 ----------

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    private UnitResponse toUnitResponse(PropertyUnit unit, String buildingName) {
        return new UnitResponse(
                unit.getId(),
                unit.getBuildingId(),
                buildingName,
                unit.getName(),
                unit.getArea(),
                unit.getRemark(),
                Objects.toString(unit.getVersion(), null));
    }

    private OwnerContactResponse toContactResponse(UUID tenantId, OwnerContact contact) {
        List<UUID> unitIds = repository.findContactUnitIds(tenantId, contact.getId());
        Map<UUID, String> unitNames = repository.findUnitNames(tenantId, unitIds);
        List<OwnerContactResponse.OwnerContactUnitItem> units = unitIds.stream()
                .map(uid -> new OwnerContactResponse.OwnerContactUnitItem(uid, unitNames.get(uid)))
                .toList();
        return new OwnerContactResponse(
                contact.getId(),
                contact.getName(),
                contact.getPhone(),
                units,
                Objects.toString(contact.getVersion(), null));
    }

    private BindingResponse toBindingResponse(PropertyOwnerBinding binding, String unitName,
                                              OwnerAccountBrief brief) {
        return new BindingResponse(
                binding.getId(),
                binding.getUnitId(),
                unitName,
                binding.getOwnerAccountId(),
                brief != null && brief.contactName() != null ? brief.contactName() : "",
                binding.getIsPrimaryPayer(),
                binding.getEffectiveFrom(),
                binding.getEffectiveTo(),
                Objects.toString(binding.getVersion(), null));
    }

    private List<UUID> distinct(Collection<UUID> ids) {
        return ids == null ? List.of() : List.copyOf(new LinkedHashSet<>(ids));
    }

    // ---------- property.api 公开查询（P003-M2-3 假设 3：importjob 校验/确认用） ----------

    @Override
    @Transactional(readOnly = true)
    public Optional<PropertyLedgerBriefs.BuildingBrief> findBuildingByName(UUID tenantId, String name) {
        return repository.findBuildingByName(tenantId, name)
                .map(b -> new PropertyLedgerBriefs.BuildingBrief(b.getId(), b.getName(), b.getCode()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PropertyLedgerBriefs.BuildingBrief> findBuildingByCode(UUID tenantId, String code) {
        return repository.findBuildingByCode(tenantId, code)
                .map(b -> new PropertyLedgerBriefs.BuildingBrief(b.getId(), b.getName(), b.getCode()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PropertyLedgerBriefs.UnitBrief> findUnitByCode(UUID tenantId, String unitNo) {
        return repository.findUnitByName(tenantId, unitNo)
                .map(u -> new PropertyLedgerBriefs.UnitBrief(u.getId(), u.getBuildingId(), u.getName()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PropertyLedgerBriefs.ContactBrief> findContactByPhone(UUID tenantId, String phone) {
        return repository.findContactByPhone(tenantId, phone)
                .map(c -> new PropertyLedgerBriefs.ContactBrief(c.getId(), c.getName(), c.getPhone()));
    }

    // ---------- property.api 导入写入（P003-M2-3 发现 5：confirmImport 跨模块写入） ----------

    /** 参与调用方事务（confirmImport 单事务整批写入，失败整体回滚）。 */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public WriteResult upsertBuildingByName(UUID tenantId, UUID communityId, String name,
                                            String code, UUID operatorId) {
        Building building = repository.findBuildingByName(tenantId, name)
                .orElse(null);
        if (building != null) {
            if (code != null && !code.isBlank() && !code.equals(building.getCode())) {
                building.setCode(code);
                building.setUpdatedBy(operatorId);
                building.setUpdatedAt(Instant.now());
                repository.updateBuilding(building);
            }
            return new WriteResult(building.getId(), false);
        }
        if (code != null && !code.isBlank()
                && repository.findBuildingByCode(tenantId, code).isPresent()) {
            throw new BusinessException("DUPLICATE_BUILDING_CODE", HttpStatus.CONFLICT,
                    "楼栋编码已被其他楼栋占用：" + code);
        }
        building = new Building();
        building.setId(UUID.randomUUID());
        building.setTenantId(tenantId);
        building.setCommunityId(communityId);
        building.setName(name);
        building.setCode(code);
        building.setCreatedBy(operatorId);
        building.setCreatedAt(Instant.now());
        building.setUpdatedBy(operatorId);
        building.setUpdatedAt(Instant.now());
        repository.insertBuilding(building);
        return new WriteResult(building.getId(), true);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public WriteResult upsertUnit(UUID tenantId, UUID communityId, UUID buildingId,
                                  String unitNo, BigDecimal area, String remark, UUID operatorId) {
        PropertyUnit unit = repository.findUnitByName(tenantId, unitNo).orElse(null);
        if (unit != null) {
            boolean changed = false;
            if (!Objects.equals(unit.getArea(), area)) {
                unit.setArea(area);
                changed = true;
            }
            if (!Objects.equals(unit.getRemark(), remark)) {
                unit.setRemark(remark);
                changed = true;
            }
            if (changed) {
                unit.setUpdatedBy(operatorId);
                unit.setUpdatedAt(Instant.now());
                repository.updateUnit(unit);
            }
            return new WriteResult(unit.getId(), false);
        }
        unit = new PropertyUnit();
        unit.setId(UUID.randomUUID());
        unit.setTenantId(tenantId);
        unit.setCommunityId(communityId);
        unit.setBuildingId(buildingId);
        unit.setName(unitNo);
        unit.setArea(area);
        unit.setRemark(remark);
        unit.setCreatedBy(operatorId);
        unit.setCreatedAt(Instant.now());
        unit.setUpdatedBy(operatorId);
        unit.setUpdatedAt(Instant.now());
        repository.insertUnit(unit);
        return new WriteResult(unit.getId(), true);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public WriteResult upsertContactByPhone(UUID tenantId, UUID communityId, String name,
                                            String phone, UUID operatorId) {
        OwnerContact contact = repository.findContactByPhone(tenantId, phone).orElse(null);
        if (contact != null) {
            if (!Objects.equals(contact.getName(), name)) {
                contact.setName(name);
                contact.setUpdatedBy(operatorId);
                contact.setUpdatedAt(Instant.now());
                repository.updateContact(contact);
            }
            return new WriteResult(contact.getId(), false);
        }
        contact = new OwnerContact();
        contact.setId(UUID.randomUUID());
        contact.setTenantId(tenantId);
        contact.setCommunityId(communityId);
        contact.setName(name);
        contact.setPhone(phone);
        contact.setCreatedBy(operatorId);
        contact.setCreatedAt(Instant.now());
        contact.setUpdatedBy(operatorId);
        contact.setUpdatedAt(Instant.now());
        repository.insertContact(contact);
        return new WriteResult(contact.getId(), true);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void linkContactUnit(UUID tenantId, UUID communityId, UUID contactId,
                                UUID unitId, UUID operatorId) {
        List<UUID> existing = repository.findContactUnitIds(tenantId, contactId);
        if (existing.contains(unitId)) {
            return;
        }
        repository.insertContactUnits(tenantId, communityId, contactId, List.of(unitId));
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public WriteResult upsertBinding(UUID tenantId, UUID communityId, UUID unitId,
                                     UUID ownerAccountId, boolean isPrimaryPayer, UUID operatorId) {
        PropertyOwnerBinding binding = repository.listBindingsByUnit(tenantId, unitId).stream()
                .filter(b -> b.getOwnerAccountId().equals(ownerAccountId))
                .findFirst()
                .orElse(null);
        if (binding != null) {
            if (binding.getIsPrimaryPayer() != null
                    && binding.getIsPrimaryPayer() != isPrimaryPayer) {
                binding.setIsPrimaryPayer(isPrimaryPayer);
                binding.setUpdatedBy(operatorId);
                binding.setUpdatedAt(Instant.now());
                repository.updateBinding(binding);
            }
            return new WriteResult(binding.getId(), false);
        }
        binding = new PropertyOwnerBinding();
        binding.setId(UUID.randomUUID());
        binding.setTenantId(tenantId);
        binding.setCommunityId(communityId);
        binding.setUnitId(unitId);
        binding.setOwnerAccountId(ownerAccountId);
        binding.setIsPrimaryPayer(isPrimaryPayer);
        binding.setEffectiveFrom(LocalDate.now());
        binding.setEffectiveTo(null);
        binding.setCreatedBy(operatorId);
        binding.setCreatedAt(Instant.now());
        binding.setUpdatedBy(operatorId);
        binding.setUpdatedAt(Instant.now());
        repository.insertBinding(binding);
        return new WriteResult(binding.getId(), true);
    }
}