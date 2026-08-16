-- =====================================================================
-- V7: 导入批次 + 逐行错误 + 工作流任务 + 幂等记录
-- Domain Model ENTITY-IMP-001（ImportBatch）/ STATE-IMP-001（导入批次状态机）；
-- FR-ADM-007/008/009（模板下载/上传/逐行校验/错误报告/整批确认）；
-- System Design §9.1（幂等键）、§10（Outbox/任务租约，ADR-010）、§11（文件与 Excel 导入）；
-- P003 决策 2：最小 Outbox + Worker 任务领取骨架提前到 M2；
-- ADR-009 §5/§6（FORCE RLS，application_role 无 BYPASSRLS）
-- =====================================================================

-- 1. import_batch：台账导入批次（ENTITY-IMP-001，STATE-IMP-001）
-- status: UPLOADED/VALIDATING/INVALID/READY/CONFIRMED/FAILED（契约 ImportBatchStatus）
CREATE TABLE import_batch (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    community_id     UUID         NOT NULL REFERENCES community (id),
    file_name        VARCHAR(256) NOT NULL,             -- 原文件名（仅元数据，System Design §11.1）
    template_version VARCHAR(16)  NOT NULL,             -- 模板版本（校验引擎按版本路由，假设 1）
    status           VARCHAR(20)  NOT NULL DEFAULT 'UPLOADED',
    object_key       VARCHAR(512) NOT NULL,             -- MinIO 私有对象 Key（服务端生成，不可伪造）
    total_rows       INTEGER      NOT NULL DEFAULT 0,
    valid_rows       INTEGER      NOT NULL DEFAULT 0,
    error_count      INTEGER      NOT NULL DEFAULT 0,
    summary          JSONB        NOT NULL DEFAULT '{"created":0,"updated":0,"conflicts":0}'::jsonb,
    created_by       UUID,
    version          BIGINT       NOT NULL DEFAULT 0,   -- 乐观锁（confirmImport 并发保护）
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    confirmed_at     TIMESTAMPTZ                        -- CONFIRMED 时间（契约 ImportBatchResponse）
);

CREATE INDEX idx_import_batch_tenant_created ON import_batch (tenant_id, created_at);

-- 2. import_error：逐行校验错误（结构化存储，FR-ADM-009）
-- error_code 取值参考契约 ImportErrorItem.code（REQUIRED_FIELD/INVALID_PHONE/
-- DUPLICATE_UNIT/NO_BUILDING 等），另扩展 INVALID_AREA/INVALID_FORMAT/DUPLICATE_ACCOUNT
-- 自带 tenant_id/community_id：RLS 与其余表一致直接比对，避免 Policy 子查询递归
CREATE TABLE import_error (
    id           UUID         PRIMARY KEY,
    batch_id     UUID         NOT NULL REFERENCES import_batch (id),
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    row_no       INTEGER      NOT NULL,                 -- Excel 数据行号（≥1，契约 ImportErrorItem）
    field        VARCHAR(64)  NOT NULL,
    error_code   VARCHAR(64)  NOT NULL,
    message      VARCHAR(512) NOT NULL,
    suggestion   VARCHAR(512),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_import_error_batch_row ON import_error (batch_id, row_no);

-- 3. workflow_task：异步任务（System Design §10，ADR-010，P003 决策 2 最小集）
-- status: PENDING/RUNNING/SUCCEEDED/FAILED（RETRY_WAIT/CANCELLED 留 M5，P003-M2-3 假设 4）
-- lease_until: 租约截止（RUNNING 任务过期可重领，at-least-once）
-- 不启用 RLS：基础设施表（与 spring_session 一致，P003-M2-3 发现 4）。
-- 原因：WorkerDispatcher 无 HTTP 认证上下文，跨租户领取必须绕过租户过滤；
-- 租户字段仅作任务归属记录与执行时重建 RLS 上下文（set_config）的来源。
CREATE TABLE workflow_task (
    id             UUID         PRIMARY KEY,
    tenant_id      UUID         NOT NULL REFERENCES tenant (id),
    community_id   UUID         NOT NULL REFERENCES community (id),
    type           VARCHAR(64)  NOT NULL,               -- 任务类型（如 import_validate）
    payload        JSONB        NOT NULL,               -- 任务载荷（import_batch_id 等）
    payload_version VARCHAR(16) NOT NULL DEFAULT 'v1',
    business_key   VARCHAR(128) NOT NULL,               -- 业务唯一键（批次 id）
    status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts       INTEGER      NOT NULL DEFAULT 0,
    lease_until    TIMESTAMPTZ,
    last_error     VARCHAR(1024),
    correlation_id VARCHAR(128),                        -- 关联 ID（审计/排查）
    created_by     UUID,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by     UUID,
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at   TIMESTAMPTZ                          -- SUCCEEDED/FAILED 完成时间（监控排查）
);

CREATE INDEX idx_workflow_task_claim ON workflow_task (status, lease_until);
CREATE INDEX idx_workflow_task_business ON workflow_task (business_key);

-- 4. idempotency_record：通用幂等记录（System Design §9.1，TEST-CON-003）
-- 同 Key 同请求返回首次结果（Idempotency-Replayed: true）；
-- 同 Key 不同请求 409 IDEMPOTENCY_CONFLICT；处理中返回 TASK_IN_PROGRESS
-- 复合主键 (tenant_id, key)：不同租户可独立使用相同业务键（System Design §9.1）
CREATE TABLE idempotency_record (
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    key          VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64)  NOT NULL,                 -- 请求载荷哈希（区分同 Key 不同载荷）
    response     JSONB,                                 -- 首次结果快照（RUNNING 阶段为空，COMPLETED 时写入；P003-M2-3 发现 10）
    status       VARCHAR(20)  NOT NULL,                 -- PENDING/RUNNING/COMPLETED
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ  NOT NULL,                 -- 默认 24 小时（与审批过期对齐，假设 5）
    PRIMARY KEY (tenant_id, key)
);

-- 5. RLS 启用与强制（System Design §7.1/§7.2）——每表独立 Policy 块
-- 5.1 import_batch
ALTER TABLE import_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_batch FORCE ROW LEVEL SECURITY;

CREATE POLICY import_batch_rls ON import_batch
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 5.2 import_error（租户列直接比对）
ALTER TABLE import_error ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_error FORCE ROW LEVEL SECURITY;

CREATE POLICY import_error_rls ON import_error
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 5.3 workflow_task：基础设施表，不启用 RLS（见建表注释，P003-M2-3 发现 4）

-- 5.4 idempotency_record
ALTER TABLE idempotency_record ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_record FORCE ROW LEVEL SECURITY;

CREATE POLICY idempotency_record_rls ON idempotency_record
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);