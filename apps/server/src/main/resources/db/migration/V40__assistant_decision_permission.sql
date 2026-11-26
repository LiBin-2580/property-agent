-- Java fixes the permitted action before the physical model attempt. PostgreSQL enforces
-- equality with that recorded permission without independently implementing the business rule.
ALTER TABLE assistant_dispatch_advice ADD COLUMN permitted_action text
    CHECK (permitted_action IN ('CHECK_PENDING','LIST_CANDIDATES','FINISH'));

-- Preserve the meaning of work already admitted under V39.
UPDATE assistant_dispatch_advice
   SET permitted_action=CASE
       WHEN stage='READY_TOOL' THEN decision
       WHEN phase='CHECK_PENDING' THEN 'CHECK_PENDING'
       WHEN has_pending THEN 'LIST_CANDIDATES'
       ELSE 'FINISH' END
 WHERE stage IN ('SENDING','READY_TOOL');
ALTER TABLE assistant_dispatch_advice
    DROP CONSTRAINT assistant_dispatch_advice_check3,
    ADD CONSTRAINT ck_advice_attempt_permission
        CHECK ((stage IN ('SENDING','READY_TOOL'))=(permitted_action IS NOT NULL)),
    ADD CONSTRAINT ck_advice_committed_decision
        CHECK (decision IS NULL OR decision=permitted_action);
GRANT UPDATE (permitted_action) ON assistant_dispatch_advice TO application_role;

-- Older consumers cannot persist an attempt permission. The upgraded worker drains both
-- earlier and new runs, using its own claim entry. The old entry returns no work.
ALTER FUNCTION assistant_claim_dispatch_advice() RENAME TO assistant_claim_dispatch_advice_v2;
CREATE FUNCTION assistant_claim_dispatch_advice()
RETURNS TABLE(run_id uuid,tenant_id uuid,community_id uuid,actor_id uuid)
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
    SELECT NULL::uuid,NULL::uuid,NULL::uuid,NULL::uuid WHERE false
$$;
REVOKE ALL ON FUNCTION assistant_claim_dispatch_advice() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_claim_dispatch_advice() TO application_role;
