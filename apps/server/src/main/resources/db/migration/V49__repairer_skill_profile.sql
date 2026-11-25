CREATE TABLE repairer_skill_profile (
    tenant_id UUID NOT NULL,
    community_id UUID NOT NULL,
    account_id UUID NOT NULL,
    primary_skill TEXT NOT NULL,
    secondary_skills TEXT[] NOT NULL DEFAULT '{}',
    on_duty BOOLEAN NOT NULL,
    max_active_orders INTEGER NOT NULL CHECK (max_active_orders BETWEEN 1 AND 50),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (tenant_id, community_id, account_id),
    FOREIGN KEY (tenant_id, community_id, account_id)
        REFERENCES internal_account (tenant_id, community_id, id),
    CHECK (primary_skill IN (
        'PLUMBING', 'ELECTRICAL', 'APPLIANCE', 'DECORATION', 'LOCK_HARDWARE', 'PUBLIC_FACILITY', 'GENERAL'
    )),
    CHECK (cardinality(secondary_skills) <= 6
        AND array_position(secondary_skills, NULL) IS NULL
        AND primary_skill <> ALL(secondary_skills)
        AND secondary_skills <@ ARRAY[
            'PLUMBING', 'ELECTRICAL', 'APPLIANCE', 'DECORATION', 'LOCK_HARDWARE', 'PUBLIC_FACILITY', 'GENERAL'
        ])
);

ALTER TABLE repairer_skill_profile ENABLE ROW LEVEL SECURITY;
ALTER TABLE repairer_skill_profile FORCE ROW LEVEL SECURITY;

CREATE POLICY repairer_skill_profile_scope ON repairer_skill_profile
    USING (
        tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
        AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid
    )
    WITH CHECK (
        tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
        AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid
    );

CREATE INDEX idx_work_order_active_repairer_load ON work_order (tenant_id, community_id, assigned_repairer_id)
    WHERE assigned_repairer_id IS NOT NULL AND status IN ('PENDING_ACCEPTANCE', 'IN_PROGRESS');
