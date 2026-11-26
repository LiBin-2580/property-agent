-- Dedicated assistant MODEL_CHECK runs are never picked up by the three legacy agents.
CREATE UNIQUE INDEX uq_p017_community_scope ON community (tenant_id, id);
CREATE UNIQUE INDEX uq_p017_actor_scope ON internal_account (tenant_id, community_id, id);
CREATE TABLE assistant_model_setting (
    tenant_id uuid NOT NULL, community_id uuid NOT NULL,
    model_id text NOT NULL CHECK (model_id ~ '^deepseek-[a-z0-9][a-z0-9._-]{0,70}$'),
    version bigint NOT NULL DEFAULT 1 CHECK (version BETWEEN 1 AND 9007199254740991),
    updated_at timestamptz NOT NULL DEFAULT now(), updated_by uuid,
    PRIMARY KEY (tenant_id, community_id),
    -- This is the current community setting. Historical turns and audit records have independent lifecycles.
    FOREIGN KEY (tenant_id, community_id) REFERENCES community(tenant_id,id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id, community_id, updated_by) REFERENCES internal_account(tenant_id,community_id,id)
);
INSERT INTO assistant_model_setting (tenant_id,community_id,model_id)
SELECT tenant_id,id,'deepseek-flash' FROM community WHERE status='ACTIVE';

-- Provision a newly active community once. Reactivation never rewrites the existing binding.
CREATE FUNCTION assistant_provision_model_setting()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.status='ACTIVE' AND (TG_OP='INSERT' OR OLD.status IS DISTINCT FROM NEW.status) THEN
        INSERT INTO public.assistant_model_setting(tenant_id,community_id,model_id)
        VALUES (NEW.tenant_id,NEW.id,'deepseek-flash')
        ON CONFLICT (tenant_id,community_id) DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION assistant_provision_model_setting() FROM PUBLIC;
CREATE TRIGGER provision_assistant_model_on_community
    AFTER INSERT OR UPDATE OF status ON community FOR EACH ROW EXECUTE FUNCTION assistant_provision_model_setting();

CREATE TABLE assistant_turn (
    turn_id uuid PRIMARY KEY, tenant_id uuid NOT NULL, community_id uuid NOT NULL,
    actor_id uuid NOT NULL, request_key uuid NOT NULL,
    model_id text NOT NULL CHECK (model_id ~ '^deepseek-[a-z0-9][a-z0-9._-]{0,70}$'),
    model_config_revision bigint NOT NULL CHECK (model_config_revision BETWEEN 1 AND 9007199254740991),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, community_id, actor_id, request_key),
    UNIQUE (tenant_id, community_id, actor_id, turn_id),
    FOREIGN KEY (tenant_id, community_id, actor_id) REFERENCES internal_account(tenant_id,community_id,id)
);
-- Dedicated outbox; the scoped subscriber receives only an eligible routing tuple from the claim function.
-- Holds only routing keys and lifecycle. The model binding lives in the private turn and cannot be changed by application_role.
CREATE TABLE assistant_gateway_run (
    run_id uuid PRIMARY KEY, tenant_id uuid NOT NULL, community_id uuid NOT NULL, actor_id uuid NOT NULL,
    status text NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(), started_at timestamptz, finished_at timestamptz,
    FOREIGN KEY (tenant_id,community_id,actor_id,run_id) REFERENCES assistant_turn(tenant_id,community_id,actor_id,turn_id),
    CHECK ((status='QUEUED' AND started_at IS NULL AND finished_at IS NULL)
        OR (status='RUNNING' AND started_at IS NOT NULL AND finished_at IS NULL)
        OR (status IN ('SUCCEEDED','FAILED') AND finished_at IS NOT NULL))
);
CREATE INDEX ix_p017_gateway_queue ON assistant_gateway_run(created_at,run_id) WHERE status='QUEUED';
CREATE INDEX ix_p017_gateway_orphans ON assistant_gateway_run(started_at) WHERE status='RUNNING';

ALTER TABLE assistant_model_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_model_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY assistant_model_scope ON assistant_model_setting
    USING (tenant_id=NULLIF(current_setting('app.tenant_id',true),'')::uuid
       AND community_id=NULLIF(current_setting('app.community_id',true),'')::uuid);

ALTER TABLE assistant_turn ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_turn FORCE ROW LEVEL SECURITY;
CREATE POLICY assistant_turn_scope ON assistant_turn
    USING (tenant_id=NULLIF(current_setting('app.tenant_id',true),'')::uuid
       AND community_id=NULLIF(current_setting('app.community_id',true),'')::uuid
       AND actor_id=NULLIF(current_setting('app.assistant_actor_id',true),'')::uuid);
ALTER TABLE assistant_gateway_run ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_gateway_run FORCE ROW LEVEL SECURITY;
CREATE POLICY assistant_gateway_run_scope ON assistant_gateway_run
    USING (tenant_id=NULLIF(current_setting('app.tenant_id',true),'')::uuid
       AND community_id=NULLIF(current_setting('app.community_id',true),'')::uuid
       AND actor_id=NULLIF(current_setting('app.assistant_actor_id',true),'')::uuid);

-- The dispatcher has no employee context before it claims work. This migration-owned,
-- fixed SQL function locks one eligible row; no arguments, arbitrary reads or model state.
CREATE FUNCTION assistant_claim_model_check()
RETURNS TABLE(run_id uuid,tenant_id uuid,community_id uuid,actor_id uuid)
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog AS $$
    SELECT q.run_id,q.tenant_id,q.community_id,q.actor_id FROM public.assistant_gateway_run q
    WHERE q.status='QUEUED' OR (q.status='RUNNING' AND q.started_at<clock_timestamp()-interval '60 seconds')
    ORDER BY q.created_at,q.run_id LIMIT 1 FOR UPDATE SKIP LOCKED
$$;
REVOKE ALL ON FUNCTION assistant_claim_model_check() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_claim_model_check() TO application_role;

REVOKE ALL ON assistant_model_setting,assistant_turn,assistant_gateway_run FROM application_role, PUBLIC;
GRANT SELECT,UPDATE (model_id,version,updated_at,updated_by) ON assistant_model_setting TO application_role;
GRANT SELECT,INSERT ON assistant_turn TO application_role;
GRANT SELECT,INSERT,UPDATE (status,started_at,finished_at) ON assistant_gateway_run TO application_role;
