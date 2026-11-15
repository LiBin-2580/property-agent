-- V36: 催缴策略节点参数配置（15.c/29，B05 Phase 8，FR-COL-016）
-- community 级单行配置：四个催缴节点（1/7/15/30 天）各自的启用状态与渠道。
-- 无配置行时系统默认全节点启用（SYSTEM_DEFAULT，代码内置）；配置行来源 CUSTOM。
-- 策略只参数化既有固定节点，不改变 14.d 的节点划分与 STATE-COL-001 语义。

CREATE TABLE collection_strategy (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL REFERENCES tenant (id),
    community_id  UUID          NOT NULL REFERENCES community (id),
    nodes         JSONB         NOT NULL,
    version       BIGINT        NOT NULL DEFAULT 0,
    created_by    UUID,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by    UUID,
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- community 级单行配置
CREATE UNIQUE INDEX uq_collection_strategy_community
    ON collection_strategy (tenant_id, community_id);

ALTER TABLE collection_strategy ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_strategy FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_strategy_rls ON collection_strategy
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
