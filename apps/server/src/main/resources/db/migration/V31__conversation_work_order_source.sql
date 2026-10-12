-- P016-B04-23.c：客服会话到工单的不可变来源事实。
-- 新表只记录新转单；历史工单不回填，source=null 表示无已知来源。

-- 复合外键所需候选键。来源表的复合外键确保新来源消息与会话双域一致；
-- 不对不可变的历史 Message 全表追加追溯约束，避免无关旧数据阻断升级。
CREATE UNIQUE INDEX uq_conversation_tenant_community_id
    ON conversation (tenant_id, community_id, id);

CREATE UNIQUE INDEX uq_message_tenant_community_conversation_sender
    ON message (tenant_id, community_id, conversation_id, id, sender_type);

CREATE TABLE conversation_work_order_source (
    id                     UUID         NOT NULL UNIQUE,
    tenant_id              UUID         NOT NULL REFERENCES tenant (id),
    community_id           UUID         NOT NULL REFERENCES community (id),
    conversation_id        UUID         NOT NULL,
    source_message_id      UUID         NOT NULL,
    source_sender_type     VARCHAR(20)  NOT NULL,
    work_order_id          UUID         NOT NULL,
    fingerprint_version    SMALLINT     NOT NULL DEFAULT 1,
    initial_request_hash   VARCHAR(64)  NOT NULL,
    created_by             UUID         NOT NULL,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_cwos_work_order PRIMARY KEY (tenant_id, community_id, work_order_id),
    CONSTRAINT ck_cwos_sender_type CHECK (source_sender_type IN ('OWNER', 'STAFF')),
    CONSTRAINT ck_cwos_fingerprint_version CHECK (fingerprint_version = 1),
    CONSTRAINT ck_cwos_fingerprint CHECK (initial_request_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT uq_cwos_source_message UNIQUE (tenant_id, community_id, source_message_id),
    CONSTRAINT fk_cwos_conversation_domain
        FOREIGN KEY (tenant_id, community_id, conversation_id)
        REFERENCES conversation (tenant_id, community_id, id),
    CONSTRAINT fk_cwos_message_conversation_sender
        FOREIGN KEY (tenant_id, community_id, conversation_id, source_message_id, source_sender_type)
        REFERENCES message (tenant_id, community_id, conversation_id, id, sender_type),
    CONSTRAINT fk_cwos_work_order_domain
        FOREIGN KEY (tenant_id, community_id, work_order_id)
        REFERENCES work_order (tenant_id, community_id, id),
    CONSTRAINT fk_cwos_created_by_domain
        FOREIGN KEY (tenant_id, community_id, created_by)
        REFERENCES internal_account (tenant_id, community_id, id)
);

CREATE INDEX idx_cwos_conversation_created
    ON conversation_work_order_source (tenant_id, community_id, conversation_id, created_at, work_order_id);

ALTER TABLE conversation_work_order_source ENABLE ROW LEVEL SECURITY;
ALTER TABLE conversation_work_order_source FORCE ROW LEVEL SECURITY;
CREATE POLICY conversation_work_order_source_rls ON conversation_work_order_source
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 首次比较指纹和来源映射永久保留，防止工单后续编辑改变重试判定。
CREATE OR REPLACE FUNCTION reject_conversation_work_order_source_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'conversation work-order source is immutable';
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER conversation_work_order_source_immutable
    BEFORE UPDATE OR DELETE ON conversation_work_order_source
    FOR EACH ROW EXECUTE FUNCTION reject_conversation_work_order_source_mutation();
