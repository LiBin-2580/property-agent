package com.propertyagent.server.workorder.application;

import com.propertyagent.server.config.ObjectStorageProperties;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import com.propertyagent.server.workorder.api.WorkOrderApprovalExecutionService;
import com.propertyagent.server.workorder.api.AgentWorkOrderService;
import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;
import com.propertyagent.server.workorder.api.ApprovedWorkOrderAssignment;
import com.propertyagent.server.workorder.api.StaffWorkOrderQueryPort;
import com.propertyagent.server.workorder.api.RepairDispatchEligibility;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.property.api.UnitOwnerBindingQueryService;
import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderAttachmentsReadyEvent;
import com.propertyagent.server.workorder.api.WorkOrderAttachmentTimeout;
import com.propertyagent.server.workorder.api.WorkOrderCreatedEvent;
import com.propertyagent.server.workorder.api.WorkOrderRepairAttachments;
import com.propertyagent.server.workorder.domain.WorkOrder;
import com.propertyagent.server.workorder.domain.WorkOrderAssignment;
import com.propertyagent.server.workorder.domain.WorkOrderAttachment;
import com.propertyagent.server.workorder.domain.WorkOrderEvent;
import com.propertyagent.server.workorder.dto.WorkOrderDtos;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import com.propertyagent.server.workorder.repository.ConversationWorkOrderSourceRepository;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.GetObjectArgs;
import io.minio.RemoveObjectArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;
import org.springframework.security.core.context.SecurityContextHolder;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** M5-1 work-order creation, query and atomic image upload service. */
@Service
public class WorkOrderApplicationService implements WorkOrderApprovalExecutionService, AgentWorkOrderService,
        StaffWorkOrderQueryPort, WorkOrderAttachmentTimeout, WorkOrderRepairAttachments {
    private static final Logger log = LoggerFactory.getLogger(WorkOrderApplicationService.class);
    private static final Set<String> MIME = Set.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final int MAX_FILES = 9;
    private static final int MAX_CLASSIFICATION_IMAGES = 2;
    private static final long ATTACHMENT_WAIT_SECONDS = 120;
    private static final DateTimeFormatter NO_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private final WorkOrderRepository repository;
    private final Clock clock;
    private final UnitOwnerBindingQueryService bindings;
    private final CurrentActorService actors;
    private final ConversationUnitQueryService units;
    private final OwnerAccountQueryService owners;
    private final InternalAccountQueryService staff;
    private final MinioClient minio;
    private final ObjectStorageProperties storage;
    private final JdbcTemplate jdbc;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final WorkItemService workItemService;
    private final RepairerQueryService repairers;
    private final RepairDispatchEligibility dispatchEligibility;
    private final ObjectMapper objectMapper;
    private final WorkOrderApprovalCoordinationPort approvalCoordination;
    private final ConversationWorkOrderSourceRepository conversationSources;

    public WorkOrderApplicationService(WorkOrderRepository repository, Clock clock, UnitOwnerBindingQueryService bindings,
            CurrentActorService actors, ConversationUnitQueryService units, OwnerAccountQueryService owners,
            InternalAccountQueryService staff, MinioClient minio, ObjectStorageProperties storage, JdbcTemplate jdbc,
            org.springframework.context.ApplicationEventPublisher events, WorkItemService workItemService,
            RepairerQueryService repairers, RepairDispatchEligibility dispatchEligibility, ObjectMapper objectMapper,
            WorkOrderApprovalCoordinationPort approvalCoordination,
            ConversationWorkOrderSourceRepository conversationSources) {
        this.repository = repository; this.clock = clock; this.bindings = bindings; this.actors = actors;
        this.units = units; this.owners = owners; this.staff = staff;
        this.minio = minio; this.storage = storage; this.jdbc = jdbc; this.events = events;
        this.workItemService = workItemService;
        this.repairers = repairers;
        this.dispatchEligibility = dispatchEligibility;
        this.objectMapper = objectMapper;
        this.approvalCoordination = approvalCoordination;
        this.conversationSources = conversationSources;
    }

    @Transactional
    public WorkOrderDtos.CreationResult createWorkOrder(WorkOrderDtos.CreateWorkOrderRequest request, String key) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        if (key == null || key.isBlank() || key.length() > 64) throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "Idempotency-Key 必填且不超过 64 字符");
        bindings.findUnitInTenant(ctx.tenantId(), request.unitId()).orElseThrow(() -> notFound());
        String hash = hash(request.unitId() + "|" + request.category() + "|" + request.description() + "|" + request.contactPhone());
        UUID existing = claimOrReplay(ctx.tenantId(), key, hash);
        if (existing != null) return new WorkOrderDtos.CreationResult(toStaffResponse(repository.findWorkOrder(ctx.tenantId(), existing).orElseThrow()), true);
        WorkOrder wo = createStaffWorkOrderCore(ctx, request);
        completeIdempotency(ctx.tenantId(), key, wo.getId());
        return new WorkOrderDtos.CreationResult(toStaffResponse(wo), false);
    }

    /** 供同事务公开端口复用 B01 人工建单核心；幂等和来源由调用模块负责。 */
    ManualWorkOrderCommands.CreatedWorkOrder createManualWorkOrderCore(
            ManualWorkOrderCommands.Create command) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        if (!hasAuthority("ROLE-001") && !hasAuthority("ROLE-002")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权人工创建工单");
        }
        bindings.findUnitInTenant(ctx.tenantId(), command.unitId()).orElseThrow(this::notFound);
        WorkOrderDtos.CreateWorkOrderRequest request = new WorkOrderDtos.CreateWorkOrderRequest(
                command.unitId(), command.category(), command.description(), command.contactPhone());
        WorkOrder wo = createStaffWorkOrderCore(ctx, request);
        WorkOrderDtos.WorkOrderResponse response = toStaffResponse(wo);
        return new ManualWorkOrderCommands.CreatedWorkOrder(response.id(), response.no(),
                response.unitId(), response.unitName(), response.ownerName(), response.category(),
                response.description(), response.status(), response.riskLevel(),
                response.assignedRepairerId(), response.assignedRepairerName(),
                response.expectedCompletionAt(), response.cancelRequested(), response.createdAt(),
                response.updatedAt(), response.version());
    }

    ManualWorkOrderCommands.CreatedWorkOrder findManualStaffWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId) {
        TenantContext ctx = context();
        if (!ctx.tenantId().equals(tenantId) || !ctx.communityId().equals(communityId)) {
            return null;
        }
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        return repository.findWorkOrder(tenantId, workOrderId)
                .filter(order -> communityId.equals(order.getCommunityId()))
                .map(this::toStaffResponse)
                .map(response -> new ManualWorkOrderCommands.CreatedWorkOrder(response.id(), response.no(),
                        response.unitId(), response.unitName(), response.ownerName(), response.category(),
                        response.description(), response.status(), response.riskLevel(),
                        response.assignedRepairerId(), response.assignedRepairerName(),
                        response.expectedCompletionAt(), response.cancelRequested(), response.createdAt(),
                        response.updatedAt(), response.version()))
                .orElse(null);
    }

    private WorkOrder createStaffWorkOrderCore(TenantContext ctx,
                                                WorkOrderDtos.CreateWorkOrderRequest request) {
        WorkOrder wo = build(ctx, request);
        repository.insertWorkOrder(wo);
        recordEvent(ctx, wo.getId(), "CREATED", null, wo.getStatus(), "STAFF", ctx.operatorId(), staffName());
        events.publishEvent(new WorkOrderCreatedEvent(ctx.tenantId(), ctx.communityId(), wo.getId(), wo.getNo()));
        return wo;
    }

    @Transactional
    public WorkOrderDtos.CreationResult createOwnerWorkOrder(WorkOrderDtos.CreateOwnerWorkOrderRequest ownerRequest, String key) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        var request = ownerRequest.order();
        if (key == null || key.isBlank() || key.length() > 64) throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "Idempotency-Key 必填且不超过 64 字符");
        if (ctx.operatorId() == null || !bindings.isBound(ctx.tenantId(), ctx.operatorId(), request.unitId())) throw notFound();
        String payload = request.unitId() + "|" + request.category() + "|" + request.description() + "|" + request.contactPhone();
        boolean attachmentsPending = Boolean.TRUE.equals(ownerRequest.attachmentsPending());
        String hash = hash(attachmentsPending ? payload + "|attachmentsPending" : payload);
        UUID existing = claimOrReplay(ctx.tenantId(), key, hash);
        if (existing != null) return new WorkOrderDtos.CreationResult(toOwnerResponse(repository.findWorkOrder(ctx.tenantId(), existing).orElseThrow()), true);
        WorkOrder wo = build(ctx, request); repository.insertWorkOrder(wo);
        recordEvent(ctx, wo.getId(), "CREATED", null, wo.getStatus(), "OWNER", ctx.operatorId(), "业主");
        Instant deadline = null;
        if (attachmentsPending) {
            deadline = clock.instant().plusSeconds(ATTACHMENT_WAIT_SECONDS);
            repository.beginAttachmentReadiness(ctx.tenantId(), ctx.communityId(), wo.getId(),
                    ctx.operatorId(), deadline);
        }
        events.publishEvent(new WorkOrderCreatedEvent(ctx.tenantId(), ctx.communityId(), wo.getId(), wo.getNo(), deadline));
        completeIdempotency(ctx.tenantId(), key, wo.getId());
        return new WorkOrderDtos.CreationResult(toOwnerResponse(wo), false);
    }

    @Transactional
    public void completeOwnerAttachments(UUID workOrderId, List<UUID> attachmentIds) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrderForUpdate(ctx.tenantId(), workOrderId).orElseThrow(this::notFound);
        if (ctx.operatorId() == null || !bindings.isBound(ctx.tenantId(), ctx.operatorId(), wo.getUnitId())) {
            throw notFound();
        }
        var pending = repository.pendingAttachments(ctx.tenantId(), ctx.communityId(), workOrderId);
        if (pending.isEmpty()) return;
        if (!ctx.operatorId().equals(pending.get().ownerId())) throw notFound();
        if (!clock.instant().isBefore(pending.get().deadline())) {
            finishAttachmentReadiness(ctx, wo, List.of());
            return;
        }
        var owned = repository.listAttachments(ctx.tenantId(), workOrderId).stream()
                .filter(attachment -> ctx.operatorId().equals(attachment.getUploadedBy()))
                .map(WorkOrderAttachment::getId)
                .toList();
        if (attachmentIds.stream().distinct().count() != attachmentIds.size() || !owned.containsAll(attachmentIds)) {
            throw invalidFile("附件必须为本次报修已上传的图片，且不能重复");
        }
        finishAttachmentReadiness(ctx, wo, attachmentIds.stream().limit(MAX_CLASSIFICATION_IMAGES).toList());
    }

    @Override
    @Transactional
    public void expire(UUID workOrderId) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        var order = repository.findWorkOrderForUpdate(ctx.tenantId(), workOrderId);
        if (order.isEmpty()) return;
        var pending = repository.pendingAttachments(ctx.tenantId(), ctx.communityId(), workOrderId);
        if (pending.isPresent() && !clock.instant().isBefore(pending.get().deadline())) {
            finishAttachmentReadiness(ctx, order.get(), List.of());
        }
    }

    private void finishAttachmentReadiness(TenantContext ctx, WorkOrder workOrder, List<UUID> attachmentIds) {
        boolean actionable = WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(workOrder.getStatus())
                && !workOrder.isCancelRequested() && workOrder.getClassifiedAt() == null;
        if (repository.resolveAttachmentReadiness(ctx.tenantId(), ctx.communityId(), workOrder.getId(),
                actionable ? attachmentIds : List.of()) && actionable) {
            events.publishEvent(new WorkOrderAttachmentsReadyEvent(ctx.tenantId(), ctx.communityId(), workOrder.getId()));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> resolvedIds(UUID tenantId, UUID communityId, UUID workOrderId) {
        TenantContext ctx = context();
        if (!ctx.tenantId().equals(tenantId) || !ctx.communityId().equals(communityId)) return List.of();
        repository.activateContext(tenantId, communityId);
        return repository.resolvedAttachmentIds(tenantId, communityId, workOrderId);
    }

    @Transactional(readOnly = true)
    public WorkOrderDtos.WorkOrderPage listWorkOrders(String status, String riskLevel, UUID buildingId,
            String keyword, UUID unitId, long offset, int limit) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        FilterIds filters = resolveUnitIds(ctx, buildingId, keyword, unitId);
        List<WorkOrder> items = repository.listWorkOrders(ctx.tenantId(), status, riskLevel, filters.filterUnitIds(), keyword, filters.keywordUnitIds(), offset, limit);
        long total = repository.countWorkOrders(ctx.tenantId(), status, riskLevel, filters.filterUnitIds(), keyword, filters.keywordUnitIds());
        return new WorkOrderDtos.WorkOrderPage(offset, limit, total, toStaffResponses(ctx, items));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkOrderDtos.WorkOrderStatistics getWorkOrderStatistics() {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        ZoneId timeZone = ZoneId.of("Asia/Shanghai");
        Instant asOf = clock.instant();
        LocalDate endDate = asOf.atZone(timeZone).toLocalDate();
        LocalDate startDate = endDate.minusDays(6);
        Instant startInclusive = startDate.atStartOfDay(timeZone).toInstant();
        Instant endExclusive = endDate.plusDays(1).atStartOfDay(timeZone).toInstant();
        Map<LocalDate, Long> dailyCounts = repository.countDailyCreated(
                ctx.tenantId(), ctx.communityId(), startInclusive, endExclusive);
        var slaCounts = repository.countCurrentSla(ctx.tenantId(), ctx.communityId(), asOf);
        List<WorkOrderDtos.DailyCreatedCount> trend = new ArrayList<>(7);
        for (int day = 0; day < 7; day++) {
            LocalDate date = startDate.plusDays(day);
            trend.add(new WorkOrderDtos.DailyCreatedCount(date, dailyCounts.getOrDefault(date, 0L)));
        }
        var snapshot = new WorkOrderDtos.WorkOrderSlaSnapshot(
                asOf, slaCounts.overdueCount(), slaCounts.incompleteTimeFactCount());
        return new WorkOrderDtos.WorkOrderStatistics(
                timeZone.getId(), startDate, endDate, trend, snapshot);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StaffWorkOrderQueryPort.Result queryWorkOrderOverview(
            Set<String> roles, UUID operatorId, String status, String riskLevel) {
        if (roles == null || roles.isEmpty()
                || !Set.of("ROLE-001", "ROLE-002").containsAll(roles)) {
            throw new BusinessException(
                    "TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无工单查询权限");
        }
        TenantContext current = TenantContext.current();
        if (current == null || !Objects.equals(current.operatorId(), operatorId)) {
            throw new BusinessException(
                    "TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无工单查询权限");
        }
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        ZoneId timeZone = ZoneId.of("Asia/Shanghai");
        Instant asOf = clock.instant();
        LocalDate endDate = asOf.atZone(timeZone).toLocalDate();
        LocalDate startDate = endDate.minusDays(6);
        Instant startInclusive = startDate.atStartOfDay(timeZone).toInstant();
        Instant endExclusive = endDate.plusDays(1).atStartOfDay(timeZone).toInstant();
        Map<LocalDate, Long> dailyCounts = repository.countDailyCreated(
                ctx.tenantId(), ctx.communityId(), startInclusive, endExclusive);
        var sla = repository.countCurrentSla(ctx.tenantId(), ctx.communityId(), asOf);
        List<StaffWorkOrderQueryPort.DailyCreated> trend = new ArrayList<>(7);
        for (int day = 0; day < 7; day++) {
            LocalDate date = startDate.plusDays(day);
            trend.add(new StaffWorkOrderQueryPort.DailyCreated(
                    date, dailyCounts.getOrDefault(date, 0L)));
        }
        var page = listWorkOrders(status, riskLevel, null, null, null, 0, 20);
        List<StaffWorkOrderQueryPort.Item> items = page.items().stream()
                .map(item -> new StaffWorkOrderQueryPort.Item(
                        item.no(),
                        item.category(),
                        item.status(),
                        item.riskLevel(),
                        item.cancelRequested(),
                        item.expectedCompletionAt(),
                        item.createdAt(),
                        item.updatedAt(),
                        item.assignedRepairerId() == null ? "UNASSIGNED" : "ASSIGNED"))
                .toList();
        return new StaffWorkOrderQueryPort.Result(
                page.total(), sla.overdueCount(), sla.incompleteTimeFactCount(), trend, items);
    }

    /** Resolve cross-module filters before entering workorder persistence; repository only sees work_order IDs. */
    private FilterIds resolveUnitIds(TenantContext ctx, UUID buildingId, String keyword, UUID unitId) {
        List<UUID> filterUnitIds = buildingId == null ? null : new ArrayList<>(units.findUnitIdsByBuildingId(ctx.tenantId(), buildingId));
        List<UUID> keywordUnitIds = null;
        if (keyword != null && !keyword.isBlank()) {
            keywordUnitIds = new ArrayList<>(units.findUnitIdsByUnitNameKeyword(ctx.tenantId(), keyword));
            List<UUID> ownerIds = owners.findAccountIdsByKeyword(ctx.tenantId(), keyword);
            keywordUnitIds.addAll(bindings.listUnitIdsByOwnerAccountIds(ctx.tenantId(), ownerIds));
            keywordUnitIds = new ArrayList<>(keywordUnitIds.stream().distinct().toList());
        }
        if (unitId != null) {
            if (filterUnitIds == null) filterUnitIds = new ArrayList<>(List.of(unitId));
            else filterUnitIds.retainAll(List.of(unitId));
        }
        return new FilterIds(filterUnitIds, keywordUnitIds);
    }

    private record FilterIds(List<UUID> filterUnitIds, List<UUID> keywordUnitIds) { }

    private List<WorkOrderDtos.WorkOrderResponse> toStaffResponses(TenantContext ctx, List<WorkOrder> values) {
        if (values.isEmpty()) return List.of();
        List<UUID> unitIds = values.stream().map(WorkOrder::getUnitId).distinct().toList();
        var unitNames = units.findUnitNames(ctx.tenantId(), unitIds);
        var primaryIds = bindings.listPrimaryOwnerAccountIdsByUnitIds(ctx.tenantId(), unitIds);
        var ownerBriefs = owners.findBriefs(ctx.tenantId(), primaryIds.values().stream().distinct().toList());
        var repairerIds = values.stream().map(WorkOrder::getAssignedRepairerId).filter(java.util.Objects::nonNull).distinct().toList();
        var repairerNames = staff.findDisplayNames(ctx.tenantId(), repairerIds);
        return values.stream().map(w -> new WorkOrderDtos.WorkOrderResponse(w.getId(), w.getNo(), w.getUnitId(),
                unitNames.get(w.getUnitId()), ownerContactName(primaryIds.get(w.getUnitId()), ownerBriefs),
                w.getCategory(), w.getDescription(), w.getStatus(), w.getRiskLevel(), w.getAssignedRepairerId(),
                w.getAssignedRepairerId() == null ? null : repairerNames.get(w.getAssignedRepairerId()), w.getExpectedCompletionAt(), w.isCancelRequested(),
                w.getCreatedAt(), w.getUpdatedAt(), version(w))).toList();
    }

    private List<WorkOrderDtos.OwnerWorkOrderResponse> toOwnerResponses(TenantContext ctx, List<WorkOrder> values) {
        if (values.isEmpty()) return List.of();
        var unitNames = units.findUnitNames(ctx.tenantId(), values.stream().map(WorkOrder::getUnitId).distinct().toList());
        return values.stream().map(w -> new WorkOrderDtos.OwnerWorkOrderResponse(w.getId(), w.getNo(), w.getUnitId(),
                unitNames.get(w.getUnitId()), w.getCategory(), w.getDescription(), w.getStatus(), w.isCancelRequested(),
                canOwnerCancel(w), w.getCreatedAt(), w.getCompletedAt(), version(w))).toList();
    }

    private String ownerContactName(UUID ownerId, java.util.Map<UUID, OwnerAccountBrief> briefs) {
        if (ownerId == null) return null;
        OwnerAccountBrief brief = briefs.get(ownerId);
        return brief == null ? null : brief.contactName();
    }

    @Transactional(readOnly = true)
    public WorkOrderDtos.OwnerWorkOrderPage listOwnerWorkOrders(String status, long offset, int limit) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        List<UUID> units = bindings.listBoundUnitIds(ctx.tenantId(), ctx.operatorId());
        List<WorkOrder> items = repository.listOwnerWorkOrders(ctx.tenantId(), units, status, offset, limit);
        long total = repository.countOwnerWorkOrders(ctx.tenantId(), units, status);
        return new WorkOrderDtos.OwnerWorkOrderPage(offset, limit, total, toOwnerResponses(ctx, items));
    }

    @Transactional(readOnly = true)
    public WorkOrderDtos.WorkOrderDetailResponse getWorkOrder(UUID id) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        return toStaffDetail(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional(readOnly = true)
    public WorkOrderDtos.OwnerWorkOrderDetailResponse getOwnerWorkOrder(UUID id) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound);
        if (!bindings.isBound(ctx.tenantId(), ctx.operatorId(), wo.getUnitId())) throw notFound();
        return toOwnerDetail(wo);
    }

    @Transactional
    public WorkOrderDtos.WorkOrderResponse cancelWorkOrder(UUID id, String ifMatch, WorkOrderDtos.CancelWorkOrderRequest request) {
        TenantContext ctx = context(); WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (WorkOrder.STATUS_IN_PROGRESS.equals(wo.getStatus()) || WorkOrder.STATUS_PENDING_INSPECTION.equals(wo.getStatus())) {
            if (!hasAuthority("ROLE-001")) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前状态仅经理可取消");
        } else if (!Set.of(WorkOrder.STATUS_PENDING_INFO, WorkOrder.STATUS_PENDING_ASSIGNMENT, WorkOrder.STATUS_PENDING_ACCEPTANCE).contains(wo.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许取消");
        }
        if (repository.cancelWorkOrder(ctx.tenantId(), id, versionNumber(wo), request.reason()) == 0) throw versionConflict();
        recordEvent(ctx, id, "CANCELLED", wo.getStatus(), WorkOrder.STATUS_CANCELLED, "STAFF", ctx.operatorId(), staffName(), request.reason());
        approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), id, "工单已取消");
        return toStaffResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.WorkOrderResponse rejectWorkOrder(UUID id, String ifMatch, WorkOrderDtos.RejectWorkOrderRequest request) {
        TenantContext ctx = context(); WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (!Set.of(WorkOrder.STATUS_PENDING_INFO, WorkOrder.STATUS_PENDING_ASSIGNMENT).contains(wo.getStatus())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许驳回");
        if (repository.rejectWorkOrder(ctx.tenantId(), id, versionNumber(wo), request.reason()) == 0) throw versionConflict();
        recordEvent(ctx, id, "REJECTED", wo.getStatus(), WorkOrder.STATUS_REJECTED, "STAFF", ctx.operatorId(), staffName(), request.reason());
        approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), id, "工单已驳回");
        return toStaffResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.WorkOrderResponse setExpectedCompletion(UUID id, String ifMatch, WorkOrderDtos.ExpectedCompletionRequest request) {
        TenantContext ctx = context(); WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (!hasAuthority("ROLE-001")) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅经理可调整预计完成时间");
        if (!Set.of(WorkOrder.STATUS_PENDING_INFO, WorkOrder.STATUS_PENDING_ASSIGNMENT, WorkOrder.STATUS_PENDING_ACCEPTANCE,
                WorkOrder.STATUS_IN_PROGRESS, WorkOrder.STATUS_PENDING_INSPECTION).contains(wo.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许调整预计完成时间");
        }
        if (repository.setExpectedCompletion(ctx.tenantId(), id, versionNumber(wo), request.expectedCompletionAt()) == 0) throw versionConflict();
        recordEvent(ctx, id, "EXPECTED_COMPLETION_UPDATED", wo.getStatus(), wo.getStatus(), "STAFF", ctx.operatorId(), staffName(), request.reason());
        return toStaffResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional(readOnly = true)
    public WorkOrderDtos.TimeoutSettingsResponse getTimeoutSettings(UUID id) {
        TenantContext c=context(); repository.activateContext(c.tenantId(),c.communityId());
        repository.findWorkOrder(c.tenantId(), id).orElseThrow(this::notFound);
        var rows=jdbc.query("SELECT acceptance_timeout_minutes,inspection_timeout_hours,version FROM work_order_timeout_settings WHERE tenant_id=? AND community_id=? AND work_order_id=?",(rs,n)->new int[]{rs.getInt(1),rs.getInt(2),rs.getInt(3)},c.tenantId(),c.communityId(),id);
        if(!rows.isEmpty()) return new WorkOrderDtos.TimeoutSettingsResponse(rows.get(0)[0],rows.get(0)[1],"OVERRIDE",String.valueOf(rows.get(0)[2]));
        var defaults=jdbc.query("SELECT acceptance_timeout_minutes,inspection_timeout_hours FROM work_order_timeout_settings WHERE tenant_id=? AND community_id=? AND work_order_id IS NULL",(rs,n)->new int[]{rs.getInt(1),rs.getInt(2)},c.tenantId(),c.communityId());
        int[] d=defaults.isEmpty()?new int[]{30,24}:defaults.get(0);
        return new WorkOrderDtos.TimeoutSettingsResponse(d[0],d[1],"DEFAULT","0");
    }
    @Transactional
    public WorkOrderDtos.TimeoutSettingsResponse updateTimeoutSettings(UUID id, String ifMatch, WorkOrderDtos.TimeoutSettingsRequest r) {
        TenantContext c = context();
        repository.activateContext(c.tenantId(), c.communityId());
        if (!hasAuthority("ROLE-001")) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅经理可修改超时配置");
        // 只校验工单存在 + Tenant 归属，不校验 work_order.version
        repository.findWorkOrder(c.tenantId(), id).orElseThrow(this::notFound);
        // 解析 If-Match（settings version，非工单版本）
        long expectedSettingsVersion;
        try { expectedSettingsVersion = Long.parseLong(ifMatch); } catch (Exception ex) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号无效");
        }
        // 查询当前 settings 记录
        var rows = jdbc.query(
                "SELECT version FROM work_order_timeout_settings WHERE tenant_id=? AND community_id=? AND work_order_id=?",
                (rs, n) -> rs.getLong(1), c.tenantId(), c.communityId(), id);
        if (rows.isEmpty()) {
            // 首次创建（无 override 记录），If-Match 必须为 0
            if (expectedSettingsVersion != 0) throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "超时配置版本冲突");
            try {
                // INSERT version=1（下一次更新需要 If-Match=1）
                jdbc.update("INSERT INTO work_order_timeout_settings(id,tenant_id,community_id,work_order_id,acceptance_timeout_minutes,inspection_timeout_hours,updated_by,version) VALUES(?,?,?,?,?,?,?,1)",
                        UUID.randomUUID(), c.tenantId(), c.communityId(), id, r.acceptanceTimeoutMinutes(), r.inspectionTimeoutHours(), c.operatorId());
            } catch (org.springframework.dao.DuplicateKeyException ex) {
                // 并发唯一约束冲突 → 重试读取
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "超时配置并发创建冲突，请重试");
            }
        } else {
            // 已有 override → 条件 UPDATE
            long currentVersion = rows.get(0);
            if (currentVersion != expectedSettingsVersion) throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "超时配置版本冲突");
            int updated = jdbc.update(
                    "UPDATE work_order_timeout_settings SET acceptance_timeout_minutes=?,inspection_timeout_hours=?,updated_by=?,updated_at=NOW(),version=version+1 WHERE tenant_id=? AND community_id=? AND work_order_id=? AND version=?",
                    r.acceptanceTimeoutMinutes(), r.inspectionTimeoutHours(), c.operatorId(),
                    c.tenantId(), c.communityId(), id, expectedSettingsVersion);
            if (updated == 0) throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "超时配置版本冲突");
        }
        return getTimeoutSettings(id);
    }

    @Transactional(readOnly = true)
    public DownloadedFile downloadFile(UUID fileId) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrderAttachment a = repository.findAttachment(ctx.tenantId(), fileId).orElseThrow(this::notFound);
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), a.getWorkOrderId()).orElseThrow(this::notFound);
        boolean staffAccess = hasAuthority("ROLE-001") || hasAuthority("ROLE-002");
        boolean ownerAccess = hasAuthority("ROLE-005") && bindings.isBound(ctx.tenantId(), ctx.operatorId(), wo.getUnitId());
        boolean repairerAccess = hasAuthority("ROLE-004") && ctx.operatorId() != null && ctx.operatorId().equals(wo.getAssignedRepairerId());
        if (!staffAccess && !ownerAccess && !repairerAccess) throw notFound();
        try {
            InputStream stream = minio.getObject(GetObjectArgs.builder().bucket(storage.getBucket()).object(a.getObjectKey()).build());
            return new DownloadedFile(stream, a.getFileName(), a.getMimeType());
        } catch (Exception ex) { throw internalError("文件存储服务不可用"); }
    }

    public record DownloadedFile(InputStream stream, String fileName, String mimeType) { }

    private WorkOrder loadForWrite(TenantContext ctx, UUID id, String ifMatch) {
        repository.activateContext(ctx.tenantId(), ctx.communityId()); WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound);
        long expected; try { expected = Long.parseLong(ifMatch); } catch (Exception ex) { throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号无效"); }
        if (versionNumber(wo) != expected) throw versionConflict(); return wo;
    }
    private long versionNumber(WorkOrder wo) { return wo.getVersion() == null ? 0 : wo.getVersion(); }
    private BusinessException versionConflict() { return new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "工单已被其他操作修改"); }
    private boolean hasAuthority(String role) { return SecurityContextHolder.getContext().getAuthentication() != null && SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().anyMatch(a -> role.equals(a.getAuthority())); }

    @Transactional(readOnly = true)
    public WorkOrderDtos.RepairWorkOrderPage listRepairWorkOrders(String status, long offset, int limit) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        List<WorkOrder> items = repository.listRepairWorkOrders(ctx.tenantId(), ctx.operatorId(), status, offset, limit);
        return new WorkOrderDtos.RepairWorkOrderPage(offset, limit, repository.countRepairWorkOrders(ctx.tenantId(), ctx.operatorId(), status),
                items.stream().map(this::toRepairResponse).toList());
    }

    @Transactional(readOnly = true)
    public WorkOrderDtos.RepairWorkOrderResponse getRepairWorkOrder(UUID id) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), id).filter(w -> ctx.operatorId().equals(w.getAssignedRepairerId())).orElseThrow(this::notFound);
        return toRepairResponse(wo);
    }

    @Transactional
    public WorkOrderDtos.RepairWorkOrderResponse acceptWorkOrder(UUID id, String ifMatch) {
        TenantContext ctx = context(); WorkOrder wo = repairWrite(ctx, id, ifMatch, WorkOrder.STATUS_PENDING_ACCEPTANCE);
        if (repository.updateRepairStatus(ctx.tenantId(), id, ctx.operatorId(), wo.getStatus(), WorkOrder.STATUS_IN_PROGRESS, versionNumber(wo), null, false) == 0) throw versionConflict();
        if (repository.updateCurrentAssignment(ctx.tenantId(), id, ctx.operatorId(), WorkOrderAssignment.STATUS_ACCEPTED, null) != 1) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前派单记录已变化");
        recordEvent(ctx, id, "ACCEPTED", wo.getStatus(), WorkOrder.STATUS_IN_PROGRESS, "STAFF", ctx.operatorId(), staffName());
        return toRepairResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.RepairWorkOrderResponse rejectAssignment(UUID id, String ifMatch, WorkOrderDtos.RepairRejectRequest request) {
        TenantContext ctx = context(); WorkOrder wo = repairWrite(ctx, id, ifMatch, WorkOrder.STATUS_PENDING_ACCEPTANCE);
        if (repository.updateRepairStatus(ctx.tenantId(), id, ctx.operatorId(), WorkOrder.STATUS_PENDING_ACCEPTANCE, WorkOrder.STATUS_PENDING_ASSIGNMENT, versionNumber(wo), null, true) == 0) throw versionConflict();
        if (repository.updateCurrentAssignment(ctx.tenantId(), id, ctx.operatorId(), WorkOrderAssignment.STATUS_REJECTED, request.reason()) != 1) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前派单记录已变化");
        recordEvent(ctx, id, "ASSIGNMENT_REJECTED", wo.getStatus(), WorkOrder.STATUS_PENDING_ASSIGNMENT, "STAFF", ctx.operatorId(), staffName(), request.reason());
        return toRepairResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.RepairProgressResponse addRepairProgress(UUID id, WorkOrderDtos.RepairProgressRequest request) {
        TenantContext ctx = context(); WorkOrder wo = repairWrite(ctx, id, null, WorkOrder.STATUS_IN_PROGRESS);
        if (!repository.attachmentsBelongToWorkOrder(ctx.tenantId(), id, request.attachmentIds())) throw notFound();
        UUID eventId = recordEventWithId(ctx, id, "PROGRESS_RECORDED", wo.getStatus(), wo.getStatus(), "STAFF", ctx.operatorId(), staffName(), request.content());
        return new WorkOrderDtos.RepairProgressResponse(eventId, request.content(), Instant.now());
    }

    @Transactional
    public WorkOrderDtos.RepairWorkOrderResponse completeWorkOrder(UUID id, String ifMatch, WorkOrderDtos.RepairCompleteRequest request) {
        TenantContext ctx = context(); WorkOrder wo = repairWrite(ctx, id, ifMatch, WorkOrder.STATUS_IN_PROGRESS);
        if (!repository.attachmentsBelongToWorkOrder(ctx.tenantId(), id, request.attachmentIds())) throw notFound();
        return repairTransition(id, ifMatch, WorkOrder.STATUS_IN_PROGRESS, WorkOrder.STATUS_PENDING_INSPECTION, "COMPLETED", request.summary());
    }

    @Transactional
    public WorkOrderDtos.WorkOrderResponse inspectWorkOrder(UUID id, String ifMatch, WorkOrderDtos.InspectionRequest request) {
        TenantContext ctx = context(); WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (!hasAuthority("ROLE-001") && !hasAuthority("ROLE-002")) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权验收工单");
        String target = request.passed() ? WorkOrder.STATUS_CLOSED : WorkOrder.STATUS_IN_PROGRESS;
        if (!WorkOrder.STATUS_PENDING_INSPECTION.equals(wo.getStatus())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许验收");
        if (repository.updateInspection(ctx.tenantId(), id, wo.getStatus(), target, versionNumber(wo), request.passed() && !Boolean.TRUE.equals(wo.getOwnerFeedbackSatisfied())) == 0) throw versionConflict();
        recordEvent(ctx, id, request.passed() ? "INSPECTION_PASSED" : "INSPECTION_FAILED", wo.getStatus(), target, "STAFF", ctx.operatorId(), staffName(), request.comment());
        if (request.passed()) {
            approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), id, "工单已验收关闭");
            events.publishEvent(new com.propertyagent.server.workorder.api.WorkOrderClosedEvent(
                    ctx.tenantId(), ctx.communityId(), id, wo.getUnitId()));
        }
        return toStaffResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.OwnerWorkOrderResponse submitOwnerFeedback(UUID id, String ifMatch, WorkOrderDtos.OwnerFeedbackRequest request) {
        TenantContext ctx = context(); WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (!hasAuthority("ROLE-005") || !bindings.isBound(ctx.tenantId(), ctx.operatorId(), wo.getUnitId())) throw notFound();
        if (!Set.of(WorkOrder.STATUS_PENDING_INSPECTION, WorkOrder.STATUS_CLOSED).contains(wo.getStatus())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许反馈");
        if (repository.updateOwnerFeedback(ctx.tenantId(), id, request.comment(), request.satisfied(), versionNumber(wo)) == 0) throw versionConflict();
        if (!request.satisfied()) {
            UUID completionEventId = repository.listEvents(ctx.tenantId(), id).stream().filter(e -> "COMPLETED".equals(e.getAction())).reduce((first, second) -> second).map(WorkOrderEvent::getId).orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单缺少完工发生记录"));
            String key = "work-order:inspection:" + id + ":completion:" + completionEventId;
            workItemService.createWorkItemIfAbsent(ctx.tenantId(), ctx.communityId(), "WORK_ORDER_INSPECTION", id, request.comment() == null ? "业主反馈未解决" : request.comment(), null, key);
        }
        recordEvent(ctx, id, "OWNER_FEEDBACK", wo.getStatus(), wo.getStatus(), "OWNER", ctx.operatorId(), "业主", request.comment());
        return toOwnerResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.OwnerWorkOrderResponse requestOwnerCancellation(
            UUID id, String ifMatch, WorkOrderDtos.OwnerCancelRequest request) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound);
        if (!hasAuthority("ROLE-005") || !bindings.isBound(ctx.tenantId(), ctx.operatorId(), wo.getUnitId())) {
            throw notFound();
        }
        long expected;
        try {
            expected = Long.parseLong(ifMatch);
        } catch (NumberFormatException ex) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号无效");
        }
        if (versionNumber(wo) != expected) throw versionConflict();
        if (!canOwnerCancel(wo)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许提交取消申请");
        }
        if (repository.requestOwnerCancellation(ctx.tenantId(), id, versionNumber(wo), request.reason()) == 0) {
            throw versionConflict();
        }
        recordEvent(ctx, id, "CANCEL_REQUESTED", wo.getStatus(), wo.getStatus(),
                "OWNER", ctx.operatorId(), "业主", request.reason());
        return toOwnerResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.WorkOrderResponse confirmWorkOrderReopen(UUID id, String ifMatch, WorkOrderDtos.ConfirmWorkOrderReopenRequest request) {
        TenantContext ctx = context(); WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (!hasAuthority("ROLE-001") && !hasAuthority("ROLE-002")) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权确认重开");
        if (!Set.of(WorkOrder.STATUS_CLOSED, WorkOrder.STATUS_PENDING_INSPECTION).contains(wo.getStatus())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许确认重开");
        if (!wo.isReopenRequested()) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "没有待确认的重开申请");
        if (repository.confirmReopen(ctx.tenantId(), id, wo.getStatus(), request.approved(), versionNumber(wo)) == 0) throw versionConflict();
        recordEvent(ctx, id, request.approved() ? "REOPEN_CONFIRMED" : "REOPEN_REJECTED", wo.getStatus(), request.approved() ? WorkOrder.STATUS_IN_PROGRESS : wo.getStatus(), "STAFF", ctx.operatorId(), staffName(), request.comment());
        if (request.approved()) approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), id, "工单已确认重开");
        return toStaffResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    @Transactional
    public WorkOrderDtos.AssignmentCommandResult assignWorkOrder(UUID id, String ifMatch, String idempotencyKey, WorkOrderDtos.AssignmentRequest request) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder current = repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound);
        if (!hasAuthority("ROLE-001") && !hasAuthority("ROLE-002")) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权派单");
        String hash = hash(String.valueOf(request.repairerId()) + "|" + request.expectedCompletionAt() + "|" + request.reason() + "|" + request.previousRequestId());
        UUID replay = claimOrReplay(ctx.tenantId(), idempotencyKey, hash);
        if (replay != null) {
            if (WorkOrder.RISK_L3.equals(current.getRiskLevel())) return new WorkOrderDtos.AssignmentCommandResult(new WorkOrderDtos.AssignmentDeferredResponse("WORK_ITEM_CREATED", null, replay, "L3 高风险，已转人工"), true);
            if (!WorkOrder.RISK_NORMAL.equals(current.getRiskLevel())) return new WorkOrderDtos.AssignmentCommandResult(new WorkOrderDtos.AssignmentDeferredResponse("PENDING_APPROVAL", replay, null, "需经理审批"), true);
            try {
                String snapshot = jdbc.queryForObject("SELECT response::text FROM idempotency_record WHERE tenant_id=? AND key=?", String.class, ctx.tenantId(), idempotencyKey);
                return new WorkOrderDtos.AssignmentCommandResult(objectMapper.readValue(snapshot, WorkOrderDtos.WorkOrderResponse.class), true);
            } catch (Exception ex) { throw new IllegalStateException("幂等记录缺少派单响应快照", ex); }
        }
        WorkOrder wo = loadForWrite(ctx, id, ifMatch);
        if (!WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(wo.getStatus())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许派单");
        // 人工指定的候选在所有风险分支前校验；不改变 L2 审批和 L3 转人工门禁。
        if (request.repairerId() != null && !isAvailableRepairer(ctx, request.repairerId())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "所选维修人员已失效或不属于当前小区");
        }
        if (WorkOrder.RISK_L3.equals(wo.getRiskLevel())) {
            UUID workItemId = workItemService.createWorkItemIfAbsent(ctx.tenantId(), ctx.communityId(), "L3_CASE", id, wo.getDescription(), null, "work-order:l3:" + id, "WORK_ORDER");
            completeIdempotencySnapshot(ctx.tenantId(), idempotencyKey, new WorkOrderDtos.AssignmentDeferredResponse("WORK_ITEM_CREATED", null, workItemId, "L3 高风险，已转人工"));
            return new WorkOrderDtos.AssignmentCommandResult(new WorkOrderDtos.AssignmentDeferredResponse("WORK_ITEM_CREATED", null, workItemId, "L3 高风险，已转人工"), false);
        }
        if (!WorkOrder.RISK_NORMAL.equals(wo.getRiskLevel())) {
            UUID candidate = request.repairerId() != null ? request.repairerId() : wo.getRecommendedRepairerId();
            String summary = wo.getNo() + " | " + unitName(wo.getUnitId()) + " | " + wo.getDescription() + " | " + wo.getStatus();
            UUID approvalId = approvalCoordination.createAssignmentApproval(ctx.tenantId(), ctx.communityId(), id,
                    versionNumber(wo), summary, ctx.operatorId(), staffName(), request.reason(),
                    new WorkOrderAssignmentPayload(candidate, request.expectedCompletionAt(), wo.getRecommendationReason() == null ? request.reason() : wo.getRecommendationReason()),
                    request.previousRequestId());
            var payload = new WorkOrderDtos.AssignmentDeferredResponse("PENDING_APPROVAL", approvalId, null, "需经理审批");
            completeIdempotencySnapshot(ctx.tenantId(), idempotencyKey, payload);
            return new WorkOrderDtos.AssignmentCommandResult(payload, false);
        }
        UUID repairer = request.repairerId() != null ? request.repairerId() : wo.getRecommendedRepairerId();
        if (repairer == null || !isAvailableRepairer(ctx, repairer)) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "没有可用维修人员");
        if (repository.assignRepairer(ctx.tenantId(), id, repairer, versionNumber(wo), request.expectedCompletionAt()) == 0) throw versionConflict();
        WorkOrderAssignment a = new WorkOrderAssignment(); a.setId(UUID.randomUUID()); a.setTenantId(ctx.tenantId()); a.setCommunityId(ctx.communityId()); a.setWorkOrderId(id); a.setRepairerId(repairer); a.setAssignedByType(hasAuthority("ROLE-001") || hasAuthority("ROLE-002") ? "STAFF" : "SYSTEM"); a.setAssignedBy(ctx.operatorId()); a.setReason(request.reason()); a.setAssignedAt(Instant.now()); a.setStatus(WorkOrderAssignment.STATUS_ASSIGNED); repository.insertAssignment(a);
        recordEvent(ctx, id, "ASSIGNED", wo.getStatus(), WorkOrder.STATUS_PENDING_ACCEPTANCE, "STAFF", ctx.operatorId(), staffName(), request.reason());
        approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), id, "工单已完成派单");
        WorkOrderDtos.WorkOrderResponse payload = toStaffResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
        completeIdempotencySnapshot(ctx.tenantId(), idempotencyKey, payload);
        return new WorkOrderDtos.AssignmentCommandResult(payload, false);
    }

    /**
     * 批量入口专用的普通风险派单路径。调用者须处于独立逐项事务，且已登记完整 item hash。
     * 此路径明确拒绝 L2/L3，不能把竞态变化的高风险工单送入审批或 Agent 人工任务。
     */
    @Transactional
    public WorkOrderDtos.WorkOrderResponse assignWorkOrderForBatch(UUID id, String version,
            String idempotencyKey, String itemRequestHash, WorkOrderDtos.AssignmentRequest request) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        if (!hasAuthority("ROLE-001")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅经理可批量派单");
        }
        List<Map<String, Object>> idemRows = jdbc.queryForList(
                "SELECT request_hash,status FROM idempotency_record WHERE tenant_id=? AND key=?",
                ctx.tenantId(), idempotencyKey);
        if (idemRows.size() != 1 || !itemRequestHash.equals(String.valueOf(idemRows.get(0).get("request_hash")))
                || !"RUNNING".equals(String.valueOf(idemRows.get(0).get("status")))) {
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "逐项幂等记录与请求不匹配");
        }

        WorkOrder wo = loadForWrite(ctx, id, version);
        if (!WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(wo.getStatus())
                || !WorkOrder.RISK_NORMAL.equals(wo.getRiskLevel())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单状态或风险不符合批量派单条件");
        }
        UUID repairer = wo.getRecommendedRepairerId();
        if (repairer == null || !isAvailableRepairer(ctx, repairer)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "没有可用推荐维修人员");
        }
        if (repository.assignRepairer(ctx.tenantId(), id, repairer, versionNumber(wo), request.expectedCompletionAt()) == 0) {
            throw versionConflict();
        }
        WorkOrderAssignment assignment = new WorkOrderAssignment();
        assignment.setId(UUID.randomUUID());
        assignment.setTenantId(ctx.tenantId());
        assignment.setCommunityId(ctx.communityId());
        assignment.setWorkOrderId(id);
        assignment.setRepairerId(repairer);
        assignment.setAssignedByType("STAFF");
        assignment.setAssignedBy(ctx.operatorId());
        assignment.setReason(request.reason());
        assignment.setAssignedAt(clock.instant());
        assignment.setStatus(WorkOrderAssignment.STATUS_ASSIGNED);
        repository.insertAssignment(assignment);
        recordEvent(ctx, id, "ASSIGNED", wo.getStatus(), WorkOrder.STATUS_PENDING_ACCEPTANCE,
                "STAFF", ctx.operatorId(), staffName(), request.reason());
        approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), id, "工单已完成派单");
        WorkOrderDtos.WorkOrderResponse response = toStaffResponse(
                repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
        completeIdempotencySnapshot(ctx.tenantId(), idempotencyKey, response);
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public void validateApprovedAssignment(ApprovedWorkOrderAssignment context) {
        repository.activateContext(context.tenantId(), context.communityId());
        WorkOrder wo = repository.findWorkOrder(context.tenantId(), context.targetId())
                .orElseThrow(this::notFound);
        if (!WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(wo.getStatus())
                || versionNumber(wo) != context.targetVersion()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "工单状态或版本已变化");
        }
        UUID repairerId = context.payload().repairerId();
        if (repairerId == null) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "请选择维修人员");
        }
        if (!repairers.isActiveRepairer(context.tenantId(), context.communityId(), repairerId)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "维修人员不可用");
        }
    }

    @Override
    @Transactional
    public void executeApprovedAssignment(ApprovedWorkOrderAssignment context) {
        validateApprovedAssignment(context);
        UUID repairerId = context.payload().repairerId();
        if (repository.assignRepairer(context.tenantId(), context.targetId(), repairerId,
                context.targetVersion(), context.payload().expectedCompletionAt()) != 1) {
            throw versionConflict();
        }
        WorkOrderAssignment assignment = new WorkOrderAssignment();
        String assignmentReason = context.payload().recommendationReason();
        if (assignmentReason == null || assignmentReason.isBlank()) {
            assignmentReason = "审批通过派单";
        }
        assignment.setId(UUID.randomUUID()); assignment.setTenantId(context.tenantId());
        assignment.setCommunityId(context.communityId()); assignment.setWorkOrderId(context.targetId());
        assignment.setRepairerId(repairerId); assignment.setAssignedByType(WorkOrderAssignment.ASSIGNED_BY_STAFF);
        assignment.setAssignedBy(context.actorId()); assignment.setReason(assignmentReason);
        assignment.setAssignedAt(Instant.now()); assignment.setStatus(WorkOrderAssignment.STATUS_ASSIGNED);
        repository.insertAssignment(assignment);
        WorkOrderEvent event = new WorkOrderEvent(); event.setId(UUID.randomUUID());
        event.setTenantId(context.tenantId()); event.setCommunityId(context.communityId());
        event.setWorkOrderId(context.targetId()); event.setAction("ASSIGNED");
        event.setFromState(WorkOrder.STATUS_PENDING_ASSIGNMENT); event.setToState(WorkOrder.STATUS_PENDING_ACCEPTANCE);
        event.setActorType("STAFF"); event.setActorId(context.actorId()); event.setActorName(context.actorName());
        event.setComment(assignmentReason);
        event.setApprovalRequestId(context.approvalRequestId()); event.setOccurredAt(Instant.now());
        repository.insertEvent(event);
    }

    /**
     * Agent 创建工单（create-work-order 工具）：L1 路径，由客服 Agent 调用。
     *
     * <p>复用 createWorkOrder() 逻辑，设置 createdByType=AGENT。</p>
     */
    @Override
    @Transactional
    public UUID agentCreateWorkOrder(UUID agentRunId, UUID unitId, String description,
                                      String contactPhone, String category, UUID conversationId,
                                      UUID messageId, String idempotencyKey) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        // 校验 unitId 存在
        bindings.findUnitInTenant(ctx.tenantId(), unitId).orElseThrow(this::notFound);
        // 构建请求
        WorkOrderDtos.CreateWorkOrderRequest request = new WorkOrderDtos.CreateWorkOrderRequest(
                unitId, category != null ? category : "GENERAL", description, contactPhone);
        // 复用 createWorkOrder 逻辑（含幂等）
        WorkOrderDtos.CreationResult result = createWorkOrder(request, idempotencyKey);
        // 从 response 中提取工单 ID
        if (result.response() instanceof WorkOrderDtos.WorkOrderResponse wo) {
            return wo.id();
        }
        // replay 场景：从幂等记录中获取 ID
        throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, "创建工单失败");
    }

    /**
     * Agent 分类工单（classify-work-order 工具）：记录分类结果，不做任何派单操作。
     */
    @Override
    @Transactional
    public void agentClassifyWorkOrder(UUID agentRunId, UUID workOrderId, String category, String riskLevel,
                                       String l3Reason, UUID recommendedRepairerId,
                                       String recommendationReason, double confidence, long targetVersion) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), workOrderId).orElseThrow(this::notFound);
        if (!WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(wo.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单状态不允许分类");
        }
        if (versionNumber(wo) != targetVersion) {
            throw versionConflict();
        }
        // 校验 riskLevel 枚举值
        if (!Set.of(WorkOrder.RISK_NORMAL, WorkOrder.RISK_EMERGENCY, WorkOrder.RISK_L3).contains(riskLevel)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "非法风险等级: " + riskLevel + "，仅接受 NORMAL/EMERGENCY/L3_RISK");
        }
        // 校验 confidence 范围
        if (confidence < 0.0 || confidence > 1.0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "置信度必须在 0~1 范围内，当前值: " + confidence);
        }
        // L3_RISK 时校验 l3Reason 非空
        if (WorkOrder.RISK_L3.equals(riskLevel) && (l3Reason == null || l3Reason.isBlank())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "L3_RISK 风险等级必须提供 l3Reason");
        }
        // 推荐维修人员非空时校验是否为当前租户的有效维修人员
        if (recommendedRepairerId != null
                && !repairers.isActiveRepairer(ctx.tenantId(), ctx.communityId(), recommendedRepairerId)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "推荐维修人员不可用或不属于当前小区");
        }
        // 直接通过 JDBC 更新分类字段（避免 MyBatis-Plus 全字段更新）
        int updated = jdbc.update("""
                UPDATE work_order SET category=?, risk_level=?, l3_reason=?,
                recommended_repairer_id=?, recommendation_reason=?,
                classification_confidence=?, classified_at=NOW(), updated_at=NOW(),
                version=version+1
                WHERE tenant_id=? AND id=? AND version=?
                """,
                category, riskLevel, l3Reason,
                recommendedRepairerId, recommendationReason,
                confidence,
                ctx.tenantId(), workOrderId, targetVersion);
        if (updated == 0) {
            throw versionConflict();
        }
        recordEvent(ctx, workOrderId, "CLASSIFIED", wo.getStatus(), wo.getStatus(),
                "AGENT", agentRunId, "维修 Agent", recommendationReason);
    }

    /**
     * Agent 自动派单（auto-assign-work-order 工具）：L1 路径，assignedByType=AGENT。
     *
     * <p>L1 门禁条件（Agent Spec §7.5 FR-WO-005）：
     * 1. 状态 = PENDING_ASSIGNMENT
     * 2. 风险 = NORMAL
     * 3. 版本匹配
     * 4. 已完成分类（classified_at IS NOT NULL）
     * 5. 分类置信度 >= 0.85
     * 6. 当前唯一可用技能候选且为主专长，锁定技能档案后复核负荷
     * 7. 请求 repairerId = 工单推荐人 recommended_repairer_id
     * 任一不满足返回具体冲突码，禁止相信 Agent 自报结果。</p>
     */
    @Override
    @Transactional
    public Map<String, Object> agentAutoAssignWorkOrder(UUID agentRunId, UUID workOrderId, UUID repairerId,
                                                        String reason, long targetVersion) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrderForUpdate(ctx.tenantId(), workOrderId).orElseThrow(this::notFound);
        // 条件 1：状态校验
        if (!WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(wo.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单状态不允许派单");
        }
        // 条件 2：风险校验
        if (!WorkOrder.RISK_NORMAL.equals(wo.getRiskLevel())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "非普通风险工单不可自动派单");
        }
        // 条件 3：版本校验
        if (versionNumber(wo) != targetVersion) {
            throw versionConflict();
        }
        // 条件 4：已完成分类
        if (wo.getClassifiedAt() == null) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单尚未完成分类，不可自动派单");
        }
        // 条件 5：分类置信度达标（>= 0.85）
        if (wo.getClassificationConfidence() == null
                || wo.getClassificationConfidence().doubleValue() < 0.85) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "分类置信度不足（需要 >= 0.85），不可自动派单");
        }
        var candidates = dispatchEligibility.matching(ctx, workOrderId, wo.getCategory(), true);
        if (candidates.size() != 1 || !candidates.get(0).isPrimary(wo.getCategory())
                || !candidates.get(0).accountId().equals(repairerId)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "当前没有唯一匹配主专长且可接单的维修人员，不可自动派单");
        }
        if (!repairerId.equals(wo.getRecommendedRepairerId())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "请求的维修人员与工单推荐人不一致");
        }
        // L1 直接派单
        if (repository.assignRepairer(ctx.tenantId(), workOrderId, repairerId, targetVersion, null) == 0) {
            throw versionConflict();
        }
        WorkOrderAssignment a = new WorkOrderAssignment();
        a.setId(UUID.randomUUID()); a.setTenantId(ctx.tenantId()); a.setCommunityId(ctx.communityId());
        a.setWorkOrderId(workOrderId); a.setRepairerId(repairerId);
        a.setAssignedByType(WorkOrderAssignment.ASSIGNED_BY_AGENT);
        a.setAssignedBy(agentRunId); a.setReason(reason);
        a.setAssignedAt(Instant.now()); a.setStatus(WorkOrderAssignment.STATUS_ASSIGNED);
        repository.insertAssignment(a);
        recordEvent(ctx, workOrderId, "ASSIGNED", WorkOrder.STATUS_PENDING_ASSIGNMENT,
                WorkOrder.STATUS_PENDING_ACCEPTANCE, "AGENT", agentRunId, "维修 Agent", reason);
        approvalCoordination.invalidatePending(ctx.tenantId(), ctx.communityId(), workOrderId, "工单已完成派单");
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("outcome", "EXECUTED");
        result.put("workOrderId", workOrderId.toString());
        result.put("repairerId", repairerId.toString());
        return result;
    }

    /**
     * Agent 创建审批请求（request-approval 工具）：验证工单状态后走审批协调端口。
     */
    @Override
    @Transactional
    public UUID requestApprovalForWorkOrder(UUID agentRunId, UUID workOrderId, String reason,
                                             String expectedSideEffects, UUID previousRequestId,
                                             long targetVersion) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), workOrderId).orElseThrow(this::notFound);
        if (!WorkOrder.STATUS_PENDING_ASSIGNMENT.equals(wo.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单状态不允许创建审批请求");
        }
        if (versionNumber(wo) != targetVersion) {
            throw versionConflict();
        }
        // L3 必须直接拒绝，不可创建审批（应走 HUMAN_TASK）
        if (WorkOrder.RISK_L3.equals(wo.getRiskLevel())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "L3 高风险必须转人工，不可创建审批");
        }
        var candidates = dispatchEligibility.matching(ctx, workOrderId, wo.getCategory(), false);
        boolean hasUniquePrimaryRecommendation = candidates.size() == 1
                && candidates.get(0).isPrimary(wo.getCategory())
                && candidates.get(0).accountId().equals(wo.getRecommendedRepairerId());
        boolean confident = wo.getClassificationConfidence() != null
                && wo.getClassificationConfidence().doubleValue() >= 0.85;
        if (WorkOrder.RISK_NORMAL.equals(wo.getRiskLevel()) && hasUniquePrimaryRecommendation && confident) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "当前条件满足 L1 自动派单，无需审批");
        }
        String summary = wo.getNo() + " | " + unitName(wo.getUnitId()) + " | "
                + wo.getDescription() + " | " + wo.getStatus();
        UUID approvalRequestId = approvalCoordination.createAssignmentApproval(
                ctx.tenantId(), ctx.communityId(), workOrderId,
                versionNumber(wo), summary, agentRunId, "维修 Agent", reason,
                new WorkOrderAssignmentPayload(wo.getRecommendedRepairerId(), null, expectedSideEffects),
                previousRequestId);
        WorkOrderEvent event = new WorkOrderEvent();
        event.setId(UUID.randomUUID()); event.setTenantId(ctx.tenantId()); event.setCommunityId(ctx.communityId());
        event.setWorkOrderId(workOrderId); event.setAction("APPROVAL_REQUESTED");
        event.setFromState(wo.getStatus()); event.setToState(wo.getStatus());
        event.setActorType("AGENT"); event.setActorId(agentRunId); event.setActorName("维修 Agent");
        event.setComment(reason); event.setApprovalRequestId(approvalRequestId); event.setOccurredAt(Instant.now());
        repository.insertEvent(event);
        return approvalRequestId;
    }

    private WorkOrderDtos.RepairWorkOrderResponse repairTransition(UUID id, String ifMatch, String from, String to, String action, String comment) {
        TenantContext ctx = context(); WorkOrder wo = repairWrite(ctx, id, ifMatch, from);
        if (repository.updateRepairStatus(ctx.tenantId(), id, ctx.operatorId(), from, to, versionNumber(wo), WorkOrder.STATUS_PENDING_INSPECTION.equals(to) ? Instant.now() : null, false) == 0) throw versionConflict();
        recordEvent(ctx, id, action, from, to, "STAFF", ctx.operatorId(), staffName(), comment);
        return toRepairResponse(repository.findWorkOrder(ctx.tenantId(), id).orElseThrow(this::notFound));
    }

    private WorkOrder repairWrite(TenantContext ctx, UUID id, String ifMatch, String requiredStatus) {
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrder(ctx.tenantId(), id).filter(w -> ctx.operatorId().equals(w.getAssignedRepairerId())).orElseThrow(this::notFound);
        if (ifMatch != null) { try { if (versionNumber(wo) != Long.parseLong(ifMatch)) throw versionConflict(); } catch (NumberFormatException ex) { throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号无效"); } }
        if (!requiredStatus.equals(wo.getStatus())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不允许操作");
        return wo;
    }

    private boolean isAvailableRepairer(TenantContext ctx, UUID id) {
        return repairers.isActiveRepairer(ctx.tenantId(), ctx.communityId(), id);
    }

    private WorkOrderDtos.RepairWorkOrderResponse toRepairResponse(WorkOrder w) {
        var location = units.findUnitLocation(context().tenantId(), context().communityId(), w.getUnitId());
        String address = location == null ? null : String.join(" ", java.util.Arrays.asList(location.communityAddress(), location.buildingName(), location.unitName()).stream().filter(java.util.Objects::nonNull).toList());
        return new WorkOrderDtos.RepairWorkOrderResponse(w.getId(), w.getNo(), w.getUnitId(), location == null ? null : location.unitName(), address, w.getCategory(), w.getDescription(), w.getStatus(), w.getRiskLevel(), w.getContactPhone(), w.getExpectedCompletionAt(), files(w.getId()), timeline(w.getId()), w.getCreatedAt(), version(w));
    }

    @Transactional
    public List<WorkOrderDtos.FileReference> uploadOwnerAttachments(UUID id, List<MultipartFile> files) { return upload(id, files, false); }
    @Transactional
    public List<WorkOrderDtos.FileReference> uploadStaffAttachments(UUID id, List<MultipartFile> files) { return upload(id, files, true); }
    @Transactional
    public List<WorkOrderDtos.FileReference> uploadRepairAttachments(UUID id, List<MultipartFile> files) {
        TenantContext ctx = context();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrderForUpdate(ctx.tenantId(), id).orElseThrow(this::notFound);
        if (ctx.operatorId() == null || !Objects.equals(ctx.operatorId(), wo.getAssignedRepairerId())) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅分配给本人的工单可上传附件");
        }
        return upload(id, files, true);
    }

    private List<WorkOrderDtos.FileReference> upload(UUID id, List<MultipartFile> files, boolean staff) {
        TenantContext ctx = context(); repository.activateContext(ctx.tenantId(), ctx.communityId());
        WorkOrder wo = repository.findWorkOrderForUpdate(ctx.tenantId(), id).orElseThrow(this::notFound);
        if (!staff && !bindings.isBound(ctx.tenantId(), ctx.operatorId(), wo.getUnitId())) throw notFound();
        if (files == null || files.isEmpty() || files.size() > MAX_FILES) throw invalidFile("附件数量必须为 1-9 张");
        long existing = repository.countAttachments(ctx.tenantId(), id);
        if (existing + files.size() > MAX_FILES) throw invalidFile("附件数量必须为 1-9 张");
        try { for (MultipartFile file : files) validateImage(file); }
        catch (IOException ex) { throw invalidFile("附件无效"); }
        List<String> keys = new ArrayList<>(); List<WorkOrderDtos.FileReference> result = new ArrayList<>();
        try {
            ensureBucket();
            for (MultipartFile file : files) {
                byte[] content = file.getBytes();
                String mime = file.getContentType(); String key = "tenant/" + ctx.tenantId() + "/work-orders/" + id + "/" + UUID.randomUUID();
                minio.putObject(PutObjectArgs.builder().bucket(storage.getBucket()).object(key)
                        .stream(new ByteArrayInputStream(content), content.length, -1).contentType(mime).build());
                keys.add(key);
                WorkOrderAttachment a = new WorkOrderAttachment(); a.setId(UUID.randomUUID()); a.setTenantId(ctx.tenantId());
                a.setCommunityId(ctx.communityId()); a.setWorkOrderId(id); a.setObjectKey(key);
                a.setFileName(file.getOriginalFilename()); a.setMimeType(mime); a.setSizeBytes((long) content.length);
                a.setUploadedBy(ctx.operatorId()); a.setUploadedAt(Instant.now()); repository.insertAttachment(a);
                result.add(new WorkOrderDtos.FileReference(a.getId(), a.getFileName(), a.getMimeType(), a.getSizeBytes()));
            }
            recordEvent(ctx, id, "ATTACHMENT_UPLOADED", null, null, staff ? "STAFF" : "OWNER", ctx.operatorId(), staff ? staffName() : "业主");
            return result;
        } catch (BusinessException ex) { cleanup(keys); throw ex;
        } catch (Exception ex) {
            cleanup(keys);
            log.error("work_order_attachment_upload_failed workOrderId={} actorId={} errorType={}",
                    id, ctx.operatorId(), ex.getClass().getSimpleName());
            throw internalError("附件存储服务不可用");
        }
    }

    private void validateImage(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() <= 0 || file.getSize() > MAX_BYTES
                || file.getContentType() == null || !MIME.contains(file.getContentType())) throw invalidFile("附件无效");
        byte[] b = file.getBytes(); String mime = file.getContentType(); boolean valid = switch (mime) {
            case "image/jpeg" -> b.length >= 2 && (b[0] & 255) == 0xff && (b[1] & 255) == 0xd8;
            case "image/png" -> b.length >= 8 && b[0] == (byte) 0x89 && b[1] == 0x50 && b[2] == 0x4e && b[3] == 0x47
                    && b[4] == 0x0d && b[5] == 0x0a && b[6] == 0x1a && b[7] == 0x0a;
            case "image/webp" -> b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
            default -> false;
        }; if (!valid) throw invalidFile("附件文件头无效");
    }

    private void ensureBucket() throws Exception { if (!minio.bucketExists(BucketExistsArgs.builder().bucket(storage.getBucket()).build())) minio.makeBucket(MakeBucketArgs.builder().bucket(storage.getBucket()).build()); }
    private void cleanup(List<String> keys) { for (String key : keys) try { minio.removeObject(RemoveObjectArgs.builder().bucket(storage.getBucket()).object(key).build()); } catch (Exception ignored) { } }
    private WorkOrder build(TenantContext ctx, WorkOrderDtos.CreateWorkOrderRequest r) { WorkOrder w = new WorkOrder(); Instant now = Instant.now(); w.setId(UUID.randomUUID()); w.setTenantId(ctx.tenantId()); w.setCommunityId(ctx.communityId()); w.setUnitId(r.unitId()); w.setNo("WO-" + NO_DATE.format(now) + "-" + String.format("%06d", repository.nextWorkOrderSequence())); w.setCategory(r.category()); w.setDescription(r.description()); w.setContactPhone(r.contactPhone()); w.setStatus(WorkOrder.STATUS_PENDING_ASSIGNMENT); w.setRiskLevel(WorkOrder.RISK_NORMAL); w.setCreatedAt(now); w.setUpdatedAt(now); return w; }
    private void recordEvent(TenantContext c, UUID id, String action, String from, String to, String type, UUID actorId, String name) { recordEvent(c, id, action, from, to, type, actorId, name, null); }
    private void recordEvent(TenantContext c, UUID id, String action, String from, String to, String type, UUID actorId, String name, String comment) { WorkOrderEvent e = new WorkOrderEvent(); e.setId(UUID.randomUUID()); e.setTenantId(c.tenantId()); e.setCommunityId(c.communityId()); e.setWorkOrderId(id); e.setAction(action); e.setFromState(from); e.setToState(to); e.setActorType(type); e.setActorId(actorId); e.setActorName(name); e.setComment(comment); e.setOccurredAt(Instant.now()); repository.insertEvent(e); }
    private UUID recordEventWithId(TenantContext c, UUID id, String action, String from, String to, String type, UUID actorId, String name, String comment) { WorkOrderEvent e = new WorkOrderEvent(); e.setId(UUID.randomUUID()); e.setTenantId(c.tenantId()); e.setCommunityId(c.communityId()); e.setWorkOrderId(id); e.setAction(action); e.setFromState(from); e.setToState(to); e.setActorType(type); e.setActorId(actorId); e.setActorName(name); e.setComment(comment); e.setOccurredAt(Instant.now()); repository.insertEvent(e); return e.getId(); }
    private String version(WorkOrder w) { return w.getVersion() == null ? "0" : String.valueOf(w.getVersion()); }
    private WorkOrderDtos.WorkOrderResponse toStaffResponse(WorkOrder w) { return new WorkOrderDtos.WorkOrderResponse(w.getId(), w.getNo(), w.getUnitId(), unitName(w.getUnitId()), ownerName(w.getUnitId()), w.getCategory(), w.getDescription(), w.getStatus(), w.getRiskLevel(), w.getAssignedRepairerId(), repairerName(w.getAssignedRepairerId()), w.getExpectedCompletionAt(), w.isCancelRequested(), w.getCreatedAt(), w.getUpdatedAt(), version(w)); }
    private WorkOrderDtos.OwnerWorkOrderResponse toOwnerResponse(WorkOrder w) { return new WorkOrderDtos.OwnerWorkOrderResponse(w.getId(), w.getNo(), w.getUnitId(), unitName(w.getUnitId()), w.getCategory(), w.getDescription(), w.getStatus(), w.isCancelRequested(), canOwnerCancel(w), w.getCreatedAt(), w.getCompletedAt(), version(w)); }
    private boolean canOwnerCancel(WorkOrder w) { return !w.isCancelRequested() && Set.of(WorkOrder.STATUS_PENDING_INFO, WorkOrder.STATUS_PENDING_ASSIGNMENT, WorkOrder.STATUS_PENDING_ACCEPTANCE).contains(w.getStatus()); }
    private WorkOrderDtos.WorkOrderDetailResponse toStaffDetail(WorkOrder w) {
        TenantContext ctx = context();
        WorkOrderDtos.WorkOrderConversationSource source = conversationSources
                .findByWorkOrder(ctx.tenantId(), ctx.communityId(), w.getId())
                .map(fact -> new WorkOrderDtos.WorkOrderConversationSource(
                        fact.conversationId(), fact.sourceMessageId()))
                .orElse(null);
        return new WorkOrderDtos.WorkOrderDetailResponse(w.getId(), w.getNo(), w.getUnitId(),
                unitName(w.getUnitId()), ownerName(w.getUnitId()), w.getCategory(), w.getDescription(),
                w.getStatus(), w.getRiskLevel(), w.getRecommendedRepairerId(),
                repairerName(w.getRecommendedRepairerId()), w.getRecommendationReason(),
                w.getClassificationConfidence(), w.getL3Reason(), w.getClassifiedAt(),
                w.getAssignedRepairerId(), repairerName(w.getAssignedRepairerId()),
                w.getExpectedCompletionAt(), w.isCancelRequested(), w.getCancelRequestReason(),
                w.getRejectReason(), w.getOwnerFeedback(), w.isReopenRequested(),
                w.isClosedWithoutOwnerConfirmation(), files(w.getId()), assignmentHistory(w.getId()),
                timeline(w.getId()), w.getCreatedAt(), version(w), source);
    }
    private WorkOrderDtos.OwnerWorkOrderDetailResponse toOwnerDetail(WorkOrder w) { return new WorkOrderDtos.OwnerWorkOrderDetailResponse(w.getId(), w.getNo(), w.getUnitId(), unitName(w.getUnitId()), w.getCategory(), w.getDescription(), w.getStatus(), latestEventComment(w.getId(), "PROGRESS_RECORDED"), latestEventComment(w.getId(), "COMPLETED"), w.isCancelRequested(), w.isReopenRequested(), w.isClosedWithoutOwnerConfirmation(), files(w.getId()), ownerTimeline(w.getId()), w.getCreatedAt(), version(w)); }
    private String unitName(UUID id) { return units.findUnitNames(context().tenantId(), List.of(id)).get(id); }
    private String ownerName(UUID unitId) { UUID id = bindings.listPrimaryOwnerAccountIdsByUnitIds(context().tenantId(), List.of(unitId)).get(unitId); OwnerAccountBrief brief = id == null ? null : owners.findBriefs(context().tenantId(), List.of(id)).get(id); return brief == null ? null : brief.contactName(); }
    private String repairerName(UUID id) { return id == null ? null : staff.findDisplayNames(context().tenantId(), List.of(id)).get(id); }
    private List<WorkOrderDtos.FileReference> files(UUID id) { TenantContext c = context(); return repository.listAttachments(c.tenantId(), id).stream().map(a -> new WorkOrderDtos.FileReference(a.getId(), a.getFileName(), a.getMimeType(), a.getSizeBytes())).toList(); }
    private List<WorkOrderDtos.AssignmentHistory> assignmentHistory(UUID id) { TenantContext c = context(); return repository.listAssignments(c.tenantId(), id).stream().map(a -> new WorkOrderDtos.AssignmentHistory(a.getId(), a.getRepairerId(), repairerName(a.getRepairerId()), a.getStatus(), a.getAssignedAt(), a.getAcceptedAt(), a.getRejectedAt(), a.getRejectReason())).toList(); }
    private List<WorkOrderDtos.TimelineEvent> timeline(UUID id) { TenantContext c = context(); return repository.listEvents(c.tenantId(), id).stream().map(e -> new WorkOrderDtos.TimelineEvent(e.getId(), e.getOccurredAt(), e.getActorType(), e.getActorName(), e.getAction(), e.getFromState(), e.getToState(), e.getComment(), e.getApprovalRequestId())).toList(); }
    private List<WorkOrderDtos.TimelineEvent> ownerTimeline(UUID id) {
        return timeline(id).stream()
                .filter(e -> !Set.of("CLASSIFIED", "APPROVAL_REQUESTED").contains(e.action()))
                .map(e -> "ASSIGNED".equals(e.action())
                        ? new WorkOrderDtos.TimelineEvent(e.id(), e.at(), e.actorType(), e.actorName(), e.action(),
                                e.fromState(), e.toState(), null, null)
                        : new WorkOrderDtos.TimelineEvent(e.id(), e.at(), e.actorType(), e.actorName(), e.action(),
                                e.fromState(), e.toState(), e.comment(), null))
                .toList();
    }
    private String latestEventComment(UUID id, String action) { TenantContext c = context(); return repository.listEvents(c.tenantId(), id).stream().filter(e -> action.equals(e.getAction())).reduce((first, second) -> second).map(WorkOrderEvent::getComment).orElse(null); }
    private String staffName() { return actors.currentInternalActor().map(CurrentActorService.InternalActor::displayName).orElse("物业工作人员"); }
    private UUID claimOrReplay(UUID tenant, String key, String hash) { if (key == null || key.isBlank()) throw new BusinessException("INVALID_IDEMPOTENCY_KEY", HttpStatus.BAD_REQUEST, "Idempotency-Key 必填"); List<java.util.Map<String,Object>> rows = jdbc.queryForList("SELECT request_hash,status,response FROM idempotency_record WHERE tenant_id=? AND key=?", tenant, key); if (!rows.isEmpty()) { var r = rows.get(0); if (!hash.equals(r.get("request_hash"))) throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "幂等键载荷冲突"); if ("RUNNING".equals(r.get("status"))) throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中"); String s = String.valueOf(r.get("response")); java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}").matcher(s); if (!m.find()) throw new IllegalStateException("幂等记录缺少工单 ID"); return UUID.fromString(m.group()); } int inserted = jdbc.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at) VALUES(?,?,?,'RUNNING',NOW(),NOW()+INTERVAL '24 hours') ON CONFLICT (tenant_id,key) DO NOTHING", tenant, key, hash); return inserted == 1 ? null : claimOrReplay(tenant, key, hash); }
    private void completeIdempotency(UUID tenant, String key, UUID id) { jdbc.update("UPDATE idempotency_record SET status='COMPLETED',response=?::jsonb WHERE tenant_id=? AND key=?", "{\"id\":\"" + id + "\"}", tenant, key); }
    private void completeIdempotencySnapshot(UUID tenant, String key, Object payload) {
        try { jdbc.update("UPDATE idempotency_record SET status='COMPLETED',response=?::jsonb WHERE tenant_id=? AND key=?", objectMapper.writeValueAsString(payload), tenant, key); }
        catch (Exception ex) { throw new IllegalStateException("无法保存幂等响应快照", ex); }
    }
    private TenantContext context() { TenantContext c = TenantContext.current(); if (c == null) throw new BusinessException("UNAUTHORIZED", HttpStatus.UNAUTHORIZED, "未认证"); return c; }
    private BusinessException notFound() { return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "资源不存在"); }
    private BusinessException invalidFile(String s) { return new BusinessException("INVALID_FILE", HttpStatus.BAD_REQUEST, s); }
    private BusinessException internalError(String s) { return new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, s); }
    private static String hash(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
}
