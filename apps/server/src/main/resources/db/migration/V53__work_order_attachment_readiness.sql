CREATE TABLE work_order_attachment_readiness (
    tenant_id UUID NOT NULL,
    community_id UUID NOT NULL,
    work_order_id UUID NOT NULL,
    owner_id UUID NOT NULL,
    deadline_at TIMESTAMPTZ NOT NULL,
    attachment_ids UUID[],
    PRIMARY KEY (tenant_id, community_id, work_order_id),
    FOREIGN KEY (tenant_id, community_id, work_order_id)
        REFERENCES work_order (tenant_id, community_id, id),
    CHECK (cardinality(attachment_ids) <= 2 AND array_position(attachment_ids, NULL) IS NULL)
);

ALTER TABLE work_order_attachment_readiness ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_attachment_readiness FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_attachment_readiness_rls ON work_order_attachment_readiness
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
