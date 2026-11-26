-- Null fingerprints identify bindings made before deployment proofs were available.
-- Existing history remains readable; only a fresh successful candidate can establish a seal.
ALTER TABLE assistant_model_setting
    ADD COLUMN verified_turn_id uuid,
    ADD COLUMN deployment_fingerprint text CHECK (deployment_fingerprint ~ '^[0-9a-f]{64}$'),
    ADD COLUMN capability_fingerprint text CHECK (capability_fingerprint ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_assistant_setting_proof_fields
      CHECK ((verified_turn_id IS NULL)=(deployment_fingerprint IS NULL)
         AND (verified_turn_id IS NULL)=(capability_fingerprint IS NULL));
ALTER TABLE assistant_turn
    ADD COLUMN gateway_protocol smallint NOT NULL DEFAULT 1 CHECK (gateway_protocol IN (1,2)),
    ADD COLUMN deployment_fingerprint text CHECK (deployment_fingerprint ~ '^[0-9a-f]{64}$'),
    ADD COLUMN capability_fingerprint text CHECK (capability_fingerprint ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_assistant_turn_proof_fields
      CHECK ((deployment_fingerprint IS NULL)=(capability_fingerprint IS NULL));
ALTER TABLE assistant_gateway_run
    ADD COLUMN verified_deployment_fingerprint text CHECK (verified_deployment_fingerprint ~ '^[0-9a-f]{64}$'),
    ADD COLUMN verified_capability_fingerprint text CHECK (verified_capability_fingerprint ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_assistant_successful_probe_proof
      CHECK ((verified_deployment_fingerprint IS NULL)=(verified_capability_fingerprint IS NULL)
         AND (verified_deployment_fingerprint IS NULL OR status='SUCCEEDED'));
GRANT UPDATE(verified_turn_id,deployment_fingerprint,capability_fingerprint)
    ON assistant_model_setting TO application_role;
GRANT UPDATE(verified_deployment_fingerprint,verified_capability_fingerprint)
    ON assistant_gateway_run TO application_role;

-- No previous Java writer can silently reuse an old proof after a model or deployment change.
-- The normal invoker's RLS, actor, scope and the accepted candidate's completion are all required.
CREATE FUNCTION assistant_require_deployment_proof() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
    IF NEW.version<>OLD.version+1 OR NEW.verified_turn_id IS NULL
       OR NEW.updated_by IS DISTINCT FROM NULLIF(current_setting('app.assistant_actor_id',true),'')::uuid
       OR NOT EXISTS (
          SELECT 1 FROM public.assistant_turn t JOIN public.assistant_gateway_run r ON r.run_id=t.turn_id
           WHERE t.turn_id=NEW.verified_turn_id AND t.tenant_id=OLD.tenant_id AND t.community_id=OLD.community_id
             AND t.actor_id=NEW.updated_by AND t.gateway_protocol=2 AND t.purpose='CANDIDATE_CHECK'
             AND t.model_id=NEW.model_id AND t.model_config_revision=OLD.version AND r.status='SUCCEEDED'
             AND r.finished_at>clock_timestamp()-interval '10 minutes'
             AND r.verified_deployment_fingerprint=NEW.deployment_fingerprint
             AND r.verified_capability_fingerprint=NEW.capability_fingerprint)
    THEN
        RAISE EXCEPTION 'Current verified deployment required' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION assistant_require_deployment_proof() FROM PUBLIC;
CREATE TRIGGER assistant_require_deployment_proof BEFORE UPDATE ON assistant_model_setting
    FOR EACH ROW WHEN (current_user='application_role') EXECUTE FUNCTION assistant_require_deployment_proof();

-- An old binary omits gateway_protocol, so its default 1 cannot create new unbound turns.
-- Candidates intentionally verify a proposed environment instead of inheriting the active one.
CREATE FUNCTION assistant_enforce_turn_binding() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
    IF NEW.gateway_protocol<>2 OR NOT EXISTS (
          SELECT 1 FROM public.assistant_model_setting s
           WHERE s.tenant_id=NEW.tenant_id AND s.community_id=NEW.community_id AND s.version=NEW.model_config_revision
             AND ((NEW.purpose='CANDIDATE_CHECK' AND NEW.deployment_fingerprint IS NULL)
                  OR (NEW.purpose<>'CANDIDATE_CHECK' AND NEW.model_id=s.model_id
                      AND NEW.deployment_fingerprint IS NOT DISTINCT FROM s.deployment_fingerprint
                      AND NEW.capability_fingerprint IS NOT DISTINCT FROM s.capability_fingerprint))
           FOR SHARE)
    THEN
        RAISE EXCEPTION 'Current assistant binding required' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION assistant_enforce_turn_binding() FROM PUBLIC;
CREATE TRIGGER assistant_enforce_turn_binding BEFORE INSERT ON assistant_turn
    FOR EACH ROW WHEN (current_user='application_role') EXECUTE FUNCTION assistant_enforce_turn_binding();

-- Changing the protocol must not allow a rollback dispatcher to send an unbound request.
ALTER FUNCTION assistant_claim_model_check() RENAME TO assistant_claim_model_check_v2;
CREATE FUNCTION assistant_claim_model_check()
RETURNS TABLE(run_id uuid,tenant_id uuid,community_id uuid,actor_id uuid)
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path=pg_catalog AS $$
    SELECT q.run_id,q.tenant_id,q.community_id,q.actor_id
      FROM public.assistant_gateway_run q JOIN public.assistant_turn t ON t.turn_id=q.run_id
     WHERE t.gateway_protocol=1 AND t.deployment_fingerprint IS NULL AND t.purpose='MODEL_CHECK'
       AND (q.status='QUEUED' OR (q.status='RUNNING' AND q.started_at<clock_timestamp()-interval '60 seconds'))
     ORDER BY q.created_at,q.run_id LIMIT 1 FOR UPDATE OF q SKIP LOCKED
$$;
REVOKE ALL ON FUNCTION assistant_claim_model_check() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION assistant_claim_model_check() TO application_role;
