-- V42 records remain immutable REGEX metadata. New LOOP tasks are committed before signed dispatch.
ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN engine text NOT NULL DEFAULT 'REGEX' CHECK (engine IN ('REGEX','LOOP')),
    ADD COLUMN final_step_count integer NOT NULL DEFAULT 0 CHECK (final_step_count BETWEEN 0 AND 6),
    ADD COLUMN loop_model_calls integer NOT NULL DEFAULT 0 CHECK (loop_model_calls BETWEEN 0 AND 14),
    ADD COLUMN loop_role text CHECK (loop_role IN ('ROLE-001','ROLE-002','ROLE-003')),
    ADD COLUMN loop_model_id text,
    ADD COLUMN loop_model_revision bigint,
    ADD COLUMN loop_catalog_digest char(64) CHECK (loop_catalog_digest ~ '^[0-9a-f]{64}$'),
    ADD COLUMN loop_deployment text CHECK (loop_deployment ~ '^[0-9a-f]{64}$'),
    ADD COLUMN loop_as_of_date date,
    ADD COLUMN loop_source_month date CHECK (extract(day FROM loop_source_month)=1),
    ADD COLUMN loop_source_as_of date,
    ADD COLUMN loop_source_days integer CHECK (loop_source_days BETWEEN 1 AND 3650),
    ADD COLUMN loop_last_unpaid_step integer CHECK (loop_last_unpaid_step BETWEEN 1 AND 6),
    ADD COLUMN loop_failed_unpaid_step integer CHECK (loop_failed_unpaid_step BETWEEN 1 AND 6),
    ADD COLUMN loop_failed_month date CHECK (extract(day FROM loop_failed_month)=1),
    ADD COLUMN loop_failed_as_of date,
    ADD COLUMN loop_failed_days integer CHECK (loop_failed_days BETWEEN 1 AND 3650),
    ADD COLUMN loop_retry_pinned boolean NOT NULL DEFAULT false,
    ADD COLUMN loop_failure text,
    ADD COLUMN loop_retry_cipher bytea,
    DROP CONSTRAINT assistant_finance_chat_turn_status_check,
    DROP CONSTRAINT assistant_finance_chat_turn_check,
    ADD CONSTRAINT assistant_chat_engine_state CHECK (
        (engine='REGEX' AND status IN ('PENDING','SUCCEEDED','FAILED','CLARIFY')
         AND loop_role IS NULL AND loop_as_of_date IS NULL AND loop_retry_cipher IS NULL
         AND ((status IN ('PENDING','CLARIFY') AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
           OR (status IN ('SUCCEEDED','FAILED') AND bill_month IS NOT NULL AND as_of_date IS NOT NULL)))
        OR (engine='LOOP' AND status IN ('SUBMITTED','RUNNING','SUCCEEDED','FAILED')
            AND loop_role IS NOT NULL AND loop_model_id IS NOT NULL AND loop_catalog_digest IS NOT NULL
            AND loop_model_revision BETWEEN 1 AND 9007199254740991 AND loop_model_revision IS NOT NULL
            AND loop_as_of_date IS NOT NULL
            AND ((loop_last_unpaid_step IS NULL AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
                 OR (loop_last_unpaid_step IS NOT NULL AND bill_month IS NOT NULL AND as_of_date IS NOT NULL))
            AND ((loop_source_month IS NULL AND loop_source_as_of IS NULL AND loop_source_days IS NULL)
                 OR (loop_source_month IS NOT NULL AND loop_source_as_of IS NOT NULL)))),
    ADD CONSTRAINT assistant_chat_failed_selection CHECK (
        (loop_failed_unpaid_step IS NULL AND loop_failed_month IS NULL AND loop_failed_as_of IS NULL AND loop_failed_days IS NULL)
        OR (engine='LOOP' AND loop_failed_unpaid_step IS NOT NULL AND loop_failed_month IS NOT NULL AND loop_failed_as_of IS NOT NULL)),
    ADD CONSTRAINT assistant_chat_retry_pinned CHECK (NOT loop_retry_pinned OR (engine='LOOP' AND mode='RETRY' AND loop_source_month IS NOT NULL)),
    ADD CONSTRAINT assistant_chat_turn_scope_identity UNIQUE(tenant_id, community_id, actor_id, turn_id);

GRANT UPDATE (loop_model_calls, loop_deployment, final_step_count, loop_failure, loop_retry_cipher,
              loop_last_unpaid_step,loop_failed_unpaid_step,loop_failed_month,loop_failed_as_of,loop_failed_days)
    ON assistant_finance_chat_turn TO application_role;
CREATE INDEX ix_assistant_chat_loop_active ON assistant_finance_chat_turn(created_at)
    WHERE engine='LOOP' AND status IN ('SUBMITTED','RUNNING');
CREATE INDEX ix_assistant_chat_retry_retention ON assistant_finance_chat_turn(created_at)
    WHERE loop_retry_cipher IS NOT NULL;

CREATE TABLE assistant_chat_step (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    turn_id uuid NOT NULL,
    step_no integer NOT NULL CHECK (step_no BETWEEN 1 AND 6),
    tool_id varchar(64) NOT NULL,
    args_digest char(64) NOT NULL CHECK (args_digest ~ '^[0-9a-f]{64}$'),
    status varchar(16) NOT NULL CHECK (status IN ('OK','TOOL_ERROR','REJECTED')),
    duration_ms integer NOT NULL CHECK (duration_ms >= 0),
    prompt_version varchar(80) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (turn_id,step_no),
    FOREIGN KEY (tenant_id,community_id,actor_id,turn_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,turn_id) ON DELETE CASCADE
);
ALTER TABLE assistant_chat_step ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_chat_step FORCE ROW LEVEL SECURITY;
CREATE POLICY assistant_chat_step_owner ON assistant_chat_step
    USING (tenant_id=NULLIF(current_setting('app.tenant_id',true),'')::uuid
       AND community_id=NULLIF(current_setting('app.community_id',true),'')::uuid
       AND actor_id=NULLIF(current_setting('app.assistant_actor_id',true),'')::uuid);
REVOKE ALL ON assistant_chat_step FROM PUBLIC,application_role;
GRANT SELECT, INSERT ON assistant_chat_step TO application_role;

-- A worker starts without employee context. Only globally overdue task locators can be claimed;
-- the calling transaction then binds that scope and writes the one terminal transition and audit.
CREATE FUNCTION assistant_expired_query_loops()
RETURNS TABLE (turn_id uuid, tenant_id uuid, community_id uuid, actor_id uuid)
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog AS $$
    SELECT t.turn_id,t.tenant_id,t.community_id,t.actor_id FROM public.assistant_finance_chat_turn t
     WHERE t.engine='LOOP' AND t.status IN ('SUBMITTED','RUNNING')
       AND t.created_at<=statement_timestamp()-interval '120 seconds'
       AND t.created_at>=statement_timestamp()-interval '30 days'
     ORDER BY t.created_at LIMIT 50 FOR UPDATE SKIP LOCKED
$$;
REVOKE ALL ON FUNCTION assistant_expired_query_loops() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_expired_query_loops() TO application_role;

-- The protected original question is retained only to allow explicit retries, never as chat history.
CREATE FUNCTION assistant_forget_query_loop_inputs() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog AS $$
    WITH expired AS (
        SELECT t.turn_id FROM public.assistant_finance_chat_turn t
         WHERE t.loop_retry_cipher IS NOT NULL AND t.created_at<=statement_timestamp()-interval '24 hours'
         ORDER BY t.created_at LIMIT 500 FOR UPDATE SKIP LOCKED
    ), cleared AS (
        UPDATE public.assistant_finance_chat_turn t SET loop_retry_cipher=NULL FROM expired e
         WHERE t.turn_id=e.turn_id RETURNING t.turn_id
    ) SELECT count(*)::integer FROM cleared
$$;
REVOKE ALL ON FUNCTION assistant_forget_query_loop_inputs() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_forget_query_loop_inputs() TO application_role;
