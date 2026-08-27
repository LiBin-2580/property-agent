package com.propertyagent.server.approval.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.approval.repository.ApprovalRequestRepository;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ApprovalRequestApplicationService implements ApprovalRequestService {
    private final ApprovalRequestRepository repository;
    private final CurrentActorService actors;
    private final RepairerQueryService repairers;
    private final JdbcTemplate jdbc;
    public ApprovalRequestApplicationService(ApprovalRequestRepository repository, CurrentActorService actors, RepairerQueryService repairers, JdbcTemplate jdbc) { this.repository=repository; this.actors=actors; this.repairers=repairers; this.jdbc=jdbc; }

    @Override @Transactional
    public Created createWorkOrderAssignment(UUID tenantId, UUID communityId, UUID targetId, long targetVersion, UUID requesterId, String requesterName, String reason, UUID repairerId, Instant expectedCompletionAt, UUID previousRequestId) {
        return new Created(repository.insert(tenantId, communityId, requesterId, requesterName, targetId, targetVersion, reason, repairerId, expectedCompletionAt, previousRequestId));
    }

    @Transactional(readOnly=true)
    public ApprovalDtos.ApprovalRequestPage list(String status, String scope, long offset, int limit) {
        TenantContext c=context(); activate(c); UUID requester = "mine".equals(scope) || has("ROLE-002") ? c.operatorId() : null;
        List<ApprovalDtos.ApprovalRequestResponse> items=repository.list(c.tenantId(), status, requester, offset, limit);
        return new ApprovalDtos.ApprovalRequestPage(offset,limit,repository.count(c.tenantId(),status,requester),items);
    }
    @Transactional(readOnly=true) public ApprovalDtos.ApprovalRequestResponse get(UUID id) { TenantContext c=context(); activate(c); return repository.find(c.tenantId(),id).orElseThrow(this::notFound); }
    @Transactional public ApprovalDtos.ApprovalRequestResponse approve(UUID id,String ifMatch,ApprovalDtos.ApprovalDecisionRequest req) { return decide(id,ifMatch,req,"APPROVED"); }
    @Transactional public ApprovalDtos.ApprovalRequestResponse reject(UUID id,String ifMatch,ApprovalDtos.ApprovalDecisionRequest req) { return decide(id,ifMatch,req,"REJECTED"); }
    @Transactional public ApprovalDtos.ApprovalRequestResponse returnRequest(UUID id,String ifMatch,ApprovalDtos.ApprovalDecisionRequest req) { return decide(id,ifMatch,req,"RETURNED"); }
    @Transactional public ApprovalDtos.ApprovalRequestResponse withdraw(UUID id,String ifMatch) { TenantContext c=context(); activate(c); var a=repository.find(c.tenantId(),id).orElseThrow(this::notFound); if(!c.operatorId().equals(a.requesterId())) throw new BusinessException("FORBIDDEN",HttpStatus.FORBIDDEN,"仅发起人可撤回"); update(c,id,ifMatch,"WITHDRAWN",null); return get(id); }
    @Transactional @Scheduled(fixedDelay=60000) public void expirePending() { jdbc.update("UPDATE approval_request SET status='EXPIRED',updated_at=NOW(),version=version+1 WHERE status='PENDING' AND expires_at<NOW()"); }

    private ApprovalDtos.ApprovalRequestResponse decide(UUID id,String ifMatch,ApprovalDtos.ApprovalDecisionRequest req,String target) { TenantContext c=context(); activate(c); var a=repository.find(c.tenantId(),id).orElseThrow(this::notFound); if("APPROVED".equals(target) && !has("ROLE-001")) throw new BusinessException("FORBIDDEN",HttpStatus.FORBIDDEN,"仅经理可批准工单派单"); if(!"PENDING".equals(a.status())) throw new BusinessException("STATE_CONFLICT",HttpStatus.CONFLICT,"审批不在待处理状态"); if(Instant.now().isAfter(a.expiresAt())) throw new BusinessException("STATE_CONFLICT",HttpStatus.CONFLICT,"审批已过期"); if("APPROVED".equals(target) && "WORK_ORDER_ASSIGNMENT".equals(a.actionType())) executeAssignment(c,a); update(c,id,ifMatch,target,req.comment()); return get(id); }
    private void executeAssignment(TenantContext c, ApprovalDtos.ApprovalRequestResponse a) {
        String payload = jdbc.queryForObject("SELECT payload::text FROM approval_request WHERE tenant_id=? AND id=?", String.class, c.tenantId(), a.id());
        Matcher matcher = Pattern.compile("repairerId\\\"\\s*:\\s*\\\"([0-9a-fA-F-]{36})").matcher(payload == null ? "" : payload);
        if (!matcher.find()) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "审批缺少维修人员");
        UUID repairer = UUID.fromString(matcher.group(1)); if (!repairers.isActiveRepairer(c.tenantId(), c.communityId(), repairer)) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "维修人员不可用");
        int updated = jdbc.update("UPDATE work_order SET assigned_repairer_id=?,status='PENDING_ACCEPTANCE',updated_at=NOW(),version=version+1 WHERE tenant_id=? AND id=? AND status='PENDING_ASSIGNMENT' AND version=?", repairer,c.tenantId(),a.targetId(),Long.parseLong(a.targetVersion()));
        if (updated != 1) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "工单状态或版本已变化");
        UUID assignment = UUID.randomUUID(); jdbc.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,assigned_by,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF',?,?,NOW(),'ASSIGNED')",assignment,c.tenantId(),c.communityId(),a.targetId(),repairer,c.operatorId(),a.reason());
        jdbc.update("INSERT INTO work_order_event(id,tenant_id,community_id,work_order_id,action,from_state,to_state,actor_type,actor_id,actor_name,comment,occurred_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW())",UUID.randomUUID(),c.tenantId(),c.communityId(),a.targetId(),"ASSIGNED","PENDING_ASSIGNMENT","PENDING_ACCEPTANCE","STAFF",c.operatorId(),a.requesterName(),a.reason());
    }
    private void update(TenantContext c,UUID id,String ifMatch,String target,String comment) { long v; try{v=Long.parseLong(ifMatch);}catch(Exception e){throw new BusinessException("VALIDATION_FAILED",HttpStatus.BAD_REQUEST,"If-Match 无效");} if(repository.decide(c.tenantId(),id,v,"PENDING",target,c.operatorId(),actors.currentInternalActor().map(CurrentActorService.InternalActor::displayName).orElse("物业工作人员"),comment)!=1) throw new BusinessException("VERSION_CONFLICT",HttpStatus.CONFLICT,"审批版本已变化"); }
    private void activate(TenantContext c){jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)",String.class,c.tenantId().toString());jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)",String.class,c.communityId().toString());}
    private TenantContext context(){TenantContext c=TenantContext.current();if(c==null)throw new BusinessException("UNAUTHENTICATED",HttpStatus.UNAUTHORIZED,"未认证");return c;}
    private boolean has(String role){return org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()!=null&&org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().anyMatch(a->role.equals(a.getAuthority()));}
    private BusinessException notFound(){return new BusinessException("NOT_FOUND",HttpStatus.NOT_FOUND,"审批不存在");}
}
