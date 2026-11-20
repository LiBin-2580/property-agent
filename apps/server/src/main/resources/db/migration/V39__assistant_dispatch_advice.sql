-- Keep legacy V38 turns readable; new purposes use the same immutable binding and actor/key namespace.
ALTER TABLE assistant_turn ADD COLUMN purpose text NOT NULL DEFAULT 'MODEL_CHECK'
    CHECK (purpose IN ('MODEL_CHECK','CANDIDATE_CHECK','DISPATCH_ADVICE'));
ALTER TABLE assistant_gateway_run ADD COLUMN failure_reason text;
GRANT UPDATE (failure_reason) ON assistant_gateway_run TO application_role;

CREATE TABLE assistant_dispatch_advice (
    run_id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL, community_id uuid NOT NULL, actor_id uuid NOT NULL,
    phase text NOT NULL DEFAULT 'CHECK_PENDING' CHECK (phase IN ('CHECK_PENDING','SELECT_NEXT','DONE')),
    stage text NOT NULL DEFAULT 'READY_DECISION' CHECK (stage IN ('READY_DECISION','SENDING','READY_TOOL','SUCCEEDED','FAILED')),
    attempt_id uuid, started_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(), finished_at timestamptz,
    has_pending boolean, decision text CHECK (decision IN ('CHECK_PENDING','LIST_CANDIDATES','FINISH')),
    candidate_ids uuid[], failure_reason text,
    FOREIGN KEY (tenant_id,community_id,actor_id,run_id) REFERENCES assistant_turn(tenant_id,community_id,actor_id,turn_id),
    CHECK ((stage='SENDING')=(attempt_id IS NOT NULL AND started_at IS NOT NULL)),
    CHECK ((attempt_id IS NULL)=(started_at IS NULL)),
    CHECK ((stage='READY_TOOL')=(decision IS NOT NULL)),
    CHECK (decision IS NULL OR (phase='CHECK_PENDING' AND decision='CHECK_PENDING')
        OR (phase='SELECT_NEXT' AND ((has_pending AND decision='LIST_CANDIDATES')
                               OR (NOT has_pending AND decision='FINISH')))),
    CHECK ((phase='DONE')=(stage IN ('SUCCEEDED','FAILED'))),
    CHECK ((phase='DONE')=(finished_at IS NOT NULL)),
    CHECK ((stage='FAILED')=(failure_reason IS NOT NULL)),
    CHECK (phase<>'SELECT_NEXT' OR has_pending IS NOT NULL),
    CHECK (candidate_ids IS NULL OR (stage='SUCCEEDED' AND has_pending IS TRUE))
);
CREATE INDEX ix_assistant_advice_ready ON assistant_dispatch_advice(created_at,run_id)
    WHERE stage IN ('READY_DECISION','READY_TOOL');
CREATE INDEX ix_assistant_advice_unknown ON assistant_dispatch_advice(started_at,run_id) WHERE stage='SENDING';
ALTER TABLE assistant_dispatch_advice ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_dispatch_advice FORCE ROW LEVEL SECURITY;
CREATE POLICY assistant_advice_actor_scope ON assistant_dispatch_advice
    USING (tenant_id=NULLIF(current_setting('app.tenant_id',true),'')::uuid
       AND community_id=NULLIF(current_setting('app.community_id',true),'')::uuid
       AND actor_id=NULLIF(current_setting('app.assistant_actor_id',true),'')::uuid);
REVOKE ALL ON assistant_dispatch_advice FROM PUBLIC, application_role;
GRANT SELECT,INSERT,UPDATE (phase,stage,attempt_id,started_at,finished_at,has_pending,decision,candidate_ids,failure_reason)
    ON assistant_dispatch_advice TO application_role;

-- The existing diagnostic consumer never sees these rows. Only the scoped worker can read the payload.
CREATE FUNCTION assistant_claim_dispatch_advice()
RETURNS TABLE(run_id uuid,tenant_id uuid,community_id uuid,actor_id uuid)
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path=pg_catalog AS $$
    SELECT q.run_id,q.tenant_id,q.community_id,q.actor_id FROM public.assistant_dispatch_advice q
     WHERE q.stage IN ('READY_DECISION','READY_TOOL')
        OR (q.stage='SENDING' AND q.started_at<clock_timestamp()-interval '60 seconds')
     ORDER BY q.created_at,q.run_id LIMIT 1 FOR UPDATE SKIP LOCKED
$$;
REVOKE ALL ON FUNCTION assistant_claim_dispatch_advice() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_claim_dispatch_advice() TO application_role;
