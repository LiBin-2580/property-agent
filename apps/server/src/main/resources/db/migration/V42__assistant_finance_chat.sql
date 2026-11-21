-- Operational chat receipts. No original questions, balances, names or result snapshots.
CREATE TABLE assistant_finance_chat_turn (
    turn_id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    community_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    request_key uuid NOT NULL,
    request_digest char(64) NOT NULL,
    mode text NOT NULL CHECK (mode IN ('ASK','RETRY')),
    source_turn_id uuid,
    status text NOT NULL CHECK (status IN ('PENDING','SUCCEEDED','FAILED','CLARIFY')),
    bill_month date CHECK (extract(day FROM bill_month)=1),
    as_of_date date,
    min_arrears_days integer CHECK (min_arrears_days >= 0),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (tenant_id,community_id,actor_id,request_key),
    FOREIGN KEY (tenant_id,community_id,actor_id)
        REFERENCES internal_account (tenant_id,community_id,id),
    CHECK ((status IN ('PENDING','CLARIFY') AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
        OR (status IN ('SUCCEEDED','FAILED') AND bill_month IS NOT NULL AND as_of_date IS NOT NULL)),
    CHECK (mode <> 'RETRY' OR source_turn_id IS NOT NULL)
);
CREATE INDEX ix_assistant_finance_chat_retention ON assistant_finance_chat_turn(created_at);
ALTER TABLE assistant_finance_chat_turn ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_finance_chat_turn FORCE ROW LEVEL SECURITY;
CREATE POLICY assistant_finance_chat_owner ON assistant_finance_chat_turn
    USING (tenant_id=NULLIF(current_setting('app.tenant_id',true),'')::uuid
       AND community_id=NULLIF(current_setting('app.community_id',true),'')::uuid
       AND actor_id=NULLIF(current_setting('app.assistant_actor_id',true),'')::uuid);
REVOKE ALL ON assistant_finance_chat_turn FROM PUBLIC,application_role;
GRANT SELECT,INSERT,UPDATE (status,bill_month,as_of_date,min_arrears_days)
    ON assistant_finance_chat_turn TO application_role;

-- Bounded global expiry must also reach employees who were disabled or never signed in again.
CREATE FUNCTION assistant_prune_finance_chat_turns() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog AS $$
    WITH expired AS (
        SELECT turn_id FROM public.assistant_finance_chat_turn
        WHERE created_at < statement_timestamp() - interval '30 days'
        ORDER BY created_at LIMIT 500 FOR UPDATE SKIP LOCKED
    ), removed AS (
        DELETE FROM public.assistant_finance_chat_turn t USING expired e
        WHERE t.turn_id=e.turn_id RETURNING t.turn_id
    )
    SELECT count(*)::integer FROM removed
$$;
REVOKE ALL ON FUNCTION assistant_prune_finance_chat_turns() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_prune_finance_chat_turns() TO application_role;
