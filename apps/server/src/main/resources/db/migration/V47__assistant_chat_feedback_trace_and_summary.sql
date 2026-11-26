ALTER TABLE assistant_chat_step
    ADD COLUMN started_offset_ms integer CHECK (started_offset_ms BETWEEN 0 AND 120000);
ALTER TABLE assistant_chat_model_call
    ADD COLUMN started_offset_ms integer CHECK (started_offset_ms BETWEEN 0 AND 120000),
    ADD COLUMN estimated_cost_micros_cny bigint CHECK (estimated_cost_micros_cny BETWEEN 0 AND 10000000000),
    ADD COLUMN purpose varchar(7) NOT NULL DEFAULT 'QUERY' CHECK (purpose IN ('QUERY','SUMMARY')),
    ADD CONSTRAINT assistant_chat_estimate_requires_usage
        CHECK (estimated_cost_micros_cny IS NULL OR (input_tokens IS NOT NULL AND output_tokens IS NOT NULL)),
    ADD CONSTRAINT assistant_chat_summary_model_audit
        CHECK (purpose<>'SUMMARY' OR (model_id='deepseek-flash' AND step_no IS NULL AND decision_kind IS NULL));
ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN loop_summary_deployment char(64) CHECK (loop_summary_deployment IS NULL
        OR (loop_summary_deployment ~ '^[0-9a-f]{64}$' AND engine='LOOP' AND conversation_id IS NOT NULL)),
    ADD COLUMN context_trace_digest char(64) CHECK (context_trace_digest IS NULL
        OR (context_trace_digest ~ '^[0-9a-f]{64}$' AND context_digest IS NOT NULL));
GRANT UPDATE (loop_summary_deployment,context_trace_digest)
    ON assistant_finance_chat_turn TO application_role;

CREATE TABLE assistant_chat_feedback (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    turn_id uuid NOT NULL,
    conversation_id uuid,
    model_id varchar(80) NOT NULL CHECK (model_id ~ '^[A-Za-z0-9][A-Za-z0-9_.-]*$'),
    prompt_version varchar(80) NOT NULL CHECK (prompt_version ~ '^[A-Za-z0-9][A-Za-z0-9_.-]*$'),
    helpful boolean NOT NULL,
    reason varchar(300) CHECK (reason IS NULL OR length(btrim(reason))>0),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (tenant_id,community_id,actor_id,turn_id),
    FOREIGN KEY (tenant_id,community_id,actor_id,turn_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,turn_id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id,community_id,actor_id,conversation_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,turn_id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id,community_id,actor_id,conversation_id,turn_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,conversation_id,turn_id)
        ON DELETE CASCADE
);
CREATE INDEX ix_assistant_chat_feedback_conversation
    ON assistant_chat_feedback(tenant_id,community_id,actor_id,conversation_id)
    WHERE conversation_id IS NOT NULL;

-- Cached summaries contain only constrained, structured values selected from source rows.
CREATE FUNCTION assistant_chat_valid_summary(value jsonb) RETURNS boolean
LANGUAGE plpgsql IMMUTABLE STRICT PARALLEL SAFE SET search_path=pg_catalog AS $$
DECLARE item jsonb;
BEGIN
    IF jsonb_typeof(value)<>'array' OR length(value::text)>2000 THEN RETURN false; END IF;
    IF jsonb_array_length(value) NOT BETWEEN 1 AND 3 THEN RETURN false; END IF;
    FOR item IN SELECT e FROM jsonb_array_elements(value) AS entries(e) LOOP
        IF jsonb_typeof(item)<>'object'
           OR NOT (item ?& ARRAY['period','feeType','asOfDate'])
           OR item - ARRAY['period','feeType','asOfDate','minArrearsDays'] <> '{}'::jsonb
           OR NOT coalesce(item->>'period' ~ '^[1-9][0-9]{3}-(0[1-9]|1[0-2])$', false)
           OR item->'feeType' IS DISTINCT FROM '"PROPERTY_FEE"'::jsonb
           OR NOT coalesce(item->>'asOfDate' ~ '^[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}$', false)
           OR (item ? 'minArrearsDays' AND (jsonb_typeof(item->'minArrearsDays')<>'number'
                OR item->>'minArrearsDays' !~ '^([1-9][0-9]{0,2}|[12][0-9]{3}|3[0-5][0-9]{2}|36[0-4][0-9]|3650)$'))
        THEN RETURN false; END IF;
    END LOOP;
    RETURN true;
END
$$;

CREATE TABLE assistant_chat_summary (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    source_ids uuid[] NOT NULL CHECK (cardinality(source_ids) BETWEEN 1 AND 3
        AND array_position(source_ids,NULL) IS NULL),
    source_digest char(64) NOT NULL CHECK (source_digest ~ '^[0-9a-f]{64}$'),
    projection jsonb NOT NULL CHECK (assistant_chat_valid_summary(projection)
        AND jsonb_array_length(projection)=cardinality(source_ids)),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id,community_id,actor_id,conversation_id),
    FOREIGN KEY (tenant_id,community_id,actor_id,conversation_id)
        REFERENCES assistant_chat_conversation ON DELETE CASCADE
);
CREATE INDEX ix_assistant_chat_summary_expiry ON assistant_chat_summary(expires_at);

DO $$
DECLARE scoped_table text;
BEGIN
    FOREACH scoped_table IN ARRAY ARRAY['assistant_chat_feedback','assistant_chat_summary'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', scoped_table);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', scoped_table);
        EXECUTE format('CREATE POLICY assistant_chat_owner ON %I USING ('
            'tenant_id=NULLIF(current_setting(''app.tenant_id'',true),'''')::uuid AND '
            'community_id=NULLIF(current_setting(''app.community_id'',true),'''')::uuid AND '
            'actor_id=NULLIF(current_setting(''app.assistant_actor_id'',true),'''')::uuid)', scoped_table);
        EXECUTE format('REVOKE ALL ON %I FROM PUBLIC,application_role', scoped_table);
        EXECUTE format('GRANT SELECT,INSERT,DELETE ON %I TO application_role', scoped_table);
    END LOOP;
END
$$;
GRANT UPDATE (helpful,reason,updated_at) ON assistant_chat_feedback TO application_role;
GRANT UPDATE (source_ids,source_digest,projection,expires_at) ON assistant_chat_summary TO application_role;

CREATE FUNCTION assistant_prune_chat_summaries() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path=pg_catalog AS $$
    WITH expired AS (
        SELECT tenant_id,community_id,actor_id,conversation_id FROM public.assistant_chat_summary
         WHERE expires_at<=statement_timestamp()
         ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED
    ), removed AS (
        DELETE FROM public.assistant_chat_summary s USING expired e
        WHERE (s.tenant_id,s.community_id,s.actor_id,s.conversation_id)=
              (e.tenant_id,e.community_id,e.actor_id,e.conversation_id)
        RETURNING 1
    ) SELECT count(*)::integer FROM removed
$$;
REVOKE ALL ON FUNCTION assistant_prune_chat_summaries() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_prune_chat_summaries() TO application_role;
