-- The admitted first turn remains the conversation identity and owns its 30-day lifetime.
ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN context_source_ids uuid[] NOT NULL DEFAULT '{}',
    ADD COLUMN context_digest varchar(64),
    ADD COLUMN source_total bigint CHECK (source_total >= 0),
    ADD COLUMN source_truncated boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT assistant_chat_context_source_bound CHECK (
        cardinality(context_source_ids)<=3 AND array_position(context_source_ids,NULL) IS NULL
        AND ((cardinality(context_source_ids)=0 AND context_digest IS NULL)
             OR (cardinality(context_source_ids)>0 AND context_digest IS NOT NULL AND context_digest ~ '^[0-9a-f]{64}$'
                 AND (history_source_id IS NULL OR history_source_id=ANY(context_source_ids))))
    ),
    ADD CONSTRAINT assistant_chat_source_total_bound CHECK (
        (source_total IS NULL AND NOT source_truncated)
        OR (source_total IS NOT NULL AND model_projection IS NOT NULL AND loop_last_unpaid_step IS NOT NULL)
    );
GRANT UPDATE (context_source_ids,context_digest,source_total,source_truncated)
    ON assistant_finance_chat_turn TO application_role;

ALTER TABLE assistant_finance_chat_turn DROP CONSTRAINT assistant_demo_clarify;
ALTER TABLE assistant_finance_chat_turn ADD CONSTRAINT assistant_demo_clarify CHECK (
    (engine<>'LOOP' OR status<>'CLARIFY' OR conversation_id IS NOT NULL)
    AND (clarify_options IS NULL OR (status='CLARIFY' AND cardinality(clarify_options)<=10
      AND array_position(clarify_options,NULL) IS NULL
      AND (cardinality(clarify_options)=0 OR array_to_string(clarify_options,',') ~
          '^[0-9]{4}-(0[1-9]|1[0-2])(,[0-9]{4}-(0[1-9]|1[0-2])){0,9}$')))
    AND (NOT is_clarification_reply OR source_turn_id IS NOT NULL)
    AND (NOT fixed_selection OR history_source_id IS NOT NULL)
);

ALTER TABLE assistant_finance_chat_turn ADD CONSTRAINT assistant_chat_turn_conversation_identity
    UNIQUE (tenant_id,community_id,actor_id,conversation_id,turn_id);
CREATE INDEX ix_assistant_chat_conversation_turn ON assistant_finance_chat_turn
    (tenant_id,community_id,actor_id,conversation_id,created_at DESC,turn_id DESC)
    WHERE conversation_id IS NOT NULL;

ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN loop_clarify_field varchar(16) CHECK (loop_clarify_field IN ('period','minArrearsDays')),
    ADD COLUMN loop_clarify_period date CHECK (extract(day FROM loop_clarify_period)=1),
    ADD COLUMN loop_clarify_days integer CHECK (loop_clarify_days BETWEEN 0 AND 3650),
    ADD COLUMN loop_clarify_options varchar(7)[],
    ADD CONSTRAINT assistant_chat_typed_clarification CHECK (
        (loop_clarify_field IS NULL OR (conversation_id IS NOT NULL AND status='CLARIFY'))
        AND ((loop_clarify_period IS NULL AND loop_clarify_days IS NULL)
             OR (conversation_id IS NOT NULL AND status IN ('SUBMITTED','RUNNING','CLARIFY')))
        AND (loop_clarify_options IS NULL OR (
            loop_clarify_field IS NOT NULL AND cardinality(loop_clarify_options)<=10
            AND array_position(loop_clarify_options,NULL) IS NULL
            AND (cardinality(loop_clarify_options)=0 OR
                CASE loop_clarify_field
                  WHEN 'period' THEN array_to_string(loop_clarify_options,',') ~
                    '^[1-9][0-9]{3}-(0[1-9]|1[0-2])(,[1-9][0-9]{3}-(0[1-9]|1[0-2])){0,9}$'
                  WHEN 'minArrearsDays' THEN array_to_string(loop_clarify_options,',') ~
                    '^([1-9][0-9]{0,2}|[12][0-9]{3}|3[0-5][0-9]{2}|36[0-4][0-9]|3650)(,([1-9][0-9]{0,2}|[12][0-9]{3}|3[0-5][0-9]{2}|36[0-4][0-9]|3650)){0,9}$'
                  ELSE false
                END))));
GRANT UPDATE (loop_clarify_field,loop_clarify_period,loop_clarify_days,loop_clarify_options)
    ON assistant_finance_chat_turn TO application_role;

CREATE TABLE assistant_chat_conversation (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    anchor_turn_id uuid GENERATED ALWAYS AS (conversation_id) STORED,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id,community_id,actor_id,conversation_id),
    FOREIGN KEY (tenant_id,community_id,actor_id,conversation_id,anchor_turn_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,conversation_id,turn_id)
        ON DELETE CASCADE
);

-- Legacy display remains in its original rows. Only save anchors for previously authorized history.
INSERT INTO assistant_chat_conversation(tenant_id,community_id,actor_id,conversation_id,created_at)
SELECT anchor.tenant_id,anchor.community_id,anchor.actor_id,anchor.turn_id,anchor.created_at
FROM assistant_finance_chat_turn anchor
WHERE anchor.conversation_id=anchor.turn_id AND anchor.engine='LOOP' AND anchor.mode='ASK'
  AND anchor.source_turn_id IS NULL AND anchor.created_at>statement_timestamp()-interval '30 days'
  AND EXISTS (
      SELECT 1 FROM assistant_finance_chat_turn t
      WHERE (t.tenant_id,t.community_id,t.actor_id,t.conversation_id)=
            (anchor.tenant_id,anchor.community_id,anchor.actor_id,anchor.turn_id)
        AND (t.display_question IS NOT NULL OR t.display_content IS NOT NULL OR t.model_projection IS NOT NULL)
  );

CREATE TABLE assistant_chat_message (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    turn_id uuid NOT NULL,
    role text NOT NULL CHECK (role IN ('USER','ASSISTANT')),
    content varchar(2000) NOT NULL CHECK (role<>'USER' OR char_length(content)<=300),
    created_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id,community_id,actor_id,conversation_id,turn_id,role),
    FOREIGN KEY (tenant_id,community_id,actor_id,conversation_id)
        REFERENCES assistant_chat_conversation ON DELETE CASCADE,
    FOREIGN KEY (tenant_id,community_id,actor_id,conversation_id,turn_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,conversation_id,turn_id)
        ON DELETE CASCADE
);
CREATE INDEX ix_assistant_chat_conversation_message ON assistant_chat_message
    (tenant_id,community_id,actor_id,conversation_id,created_at,turn_id);

CREATE TABLE assistant_chat_model_call (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    turn_id uuid NOT NULL,
    call_no integer NOT NULL CHECK (call_no BETWEEN 1 AND 14),
    step_no integer CHECK (step_no BETWEEN 1 AND 6),
    model_id varchar(80) NOT NULL CHECK (model_id ~ '^[A-Za-z0-9][A-Za-z0-9_.-]*$'),
    prompt_version varchar(80) NOT NULL CHECK (prompt_version ~ '^[A-Za-z0-9][A-Za-z0-9_.-]*$'),
    input_tokens integer CHECK (input_tokens >= 0),
    output_tokens integer CHECK (output_tokens >= 0),
    latency_ms integer NOT NULL CHECK (latency_ms >= 0),
    finish_reason varchar(32) CHECK (finish_reason IN ('stop','tool_calls','length','content_filter','error')),
    decision_kind varchar(7) CHECK (decision_kind IN ('TOOL','FINAL','CLARIFY')),
    invalid_output boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (tenant_id,community_id,actor_id,turn_id,call_no),
    FOREIGN KEY (tenant_id,community_id,actor_id,turn_id)
        REFERENCES assistant_finance_chat_turn(tenant_id,community_id,actor_id,turn_id) ON DELETE CASCADE
);

-- The nil bucket is the actor quota. Other buckets are the existing conversation ids.
-- Quota events contain only scoped locators, and keep their sliding window even after a deletion.
CREATE TABLE assistant_chat_quota_lock (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    bucket_id uuid NOT NULL,
    touched_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id,community_id,actor_id,bucket_id)
);

CREATE TABLE assistant_chat_quota_event (
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    bucket_id uuid NOT NULL,
    turn_id uuid NOT NULL,
    step_no integer NOT NULL CHECK (step_no BETWEEN 0 AND 6),
    intent_digest varchar(64),
    occurred_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id,community_id,actor_id,bucket_id,turn_id,step_no),
    CHECK ((step_no=0)=(bucket_id='00000000-0000-0000-0000-000000000000')),
    CHECK ((step_no=0 AND intent_digest IS NULL)
           OR (step_no>0 AND intent_digest IS NOT NULL AND intent_digest ~ '^[0-9a-f]{64}$'))
);

CREATE INDEX ix_assistant_chat_quota_window ON assistant_chat_quota_event
    (tenant_id,community_id,actor_id,bucket_id,occurred_at DESC);
CREATE INDEX ix_assistant_chat_quota_retention ON assistant_chat_quota_event(occurred_at);
CREATE INDEX ix_assistant_chat_quota_lock_retention ON assistant_chat_quota_lock(touched_at);

DO $$
DECLARE scoped_table text;
BEGIN
    FOREACH scoped_table IN ARRAY ARRAY[
        'assistant_chat_conversation','assistant_chat_message','assistant_chat_model_call',
        'assistant_chat_quota_lock','assistant_chat_quota_event'
    ] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', scoped_table);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', scoped_table);
        EXECUTE format('CREATE POLICY assistant_chat_owner ON %I USING ('
            'tenant_id=NULLIF(current_setting(''app.tenant_id'',true),'''')::uuid AND '
            'community_id=NULLIF(current_setting(''app.community_id'',true),'''')::uuid AND '
            'actor_id=NULLIF(current_setting(''app.assistant_actor_id'',true),'''')::uuid)', scoped_table);
        EXECUTE format('REVOKE ALL ON %I FROM PUBLIC,application_role', scoped_table);
        EXECUTE format('GRANT SELECT,INSERT ON %I TO application_role', scoped_table);
    END LOOP;
END
$$;

GRANT UPDATE (touched_at) ON assistant_chat_quota_lock TO application_role;

CREATE FUNCTION assistant_prune_chat_quota() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog AS $$
    WITH expired AS (
        SELECT tenant_id,community_id,actor_id,bucket_id,turn_id,step_no FROM public.assistant_chat_quota_event
         WHERE occurred_at<=statement_timestamp()-interval '24 hours'
         ORDER BY occurred_at LIMIT 500 FOR UPDATE SKIP LOCKED
    ), removed AS (
        DELETE FROM public.assistant_chat_quota_event e USING expired x
        WHERE (e.tenant_id,e.community_id,e.actor_id,e.bucket_id,e.turn_id,e.step_no)=
              (x.tenant_id,x.community_id,x.actor_id,x.bucket_id,x.turn_id,x.step_no)
        RETURNING 1
    ), stale AS (
        SELECT tenant_id,community_id,actor_id,bucket_id FROM public.assistant_chat_quota_lock
         WHERE touched_at<=statement_timestamp()-interval '24 hours'
         ORDER BY touched_at LIMIT 500 FOR UPDATE SKIP LOCKED
    ), unlocked AS (
        DELETE FROM public.assistant_chat_quota_lock l USING stale x
        WHERE (l.tenant_id,l.community_id,l.actor_id,l.bucket_id)=(x.tenant_id,x.community_id,x.actor_id,x.bucket_id)
        RETURNING 1
    )
    SELECT ((SELECT count(*) FROM removed)+(SELECT count(*) FROM unlocked))::integer
$$;
REVOKE ALL ON FUNCTION assistant_prune_chat_quota() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_prune_chat_quota() TO application_role;
