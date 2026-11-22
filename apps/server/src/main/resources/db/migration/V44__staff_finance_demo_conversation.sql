-- One accepted first turn is the conversation anchor. V42 owner RLS and 30-day pruning
-- cover all fields. References are locators only and never extend the source lifetime.
CREATE FUNCTION assistant_demo_valid_bill_nos(numbers jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE SET search_path = pg_catalog AS $$
    SELECT CASE WHEN jsonb_typeof(numbers)='array' THEN (
        SELECT count(*) BETWEEN 1 AND 20 AND count(DISTINCT item)=count(*)
           AND bool_and(item::text ~ '^"[A-Z][0-9]{2}"$')
        FROM jsonb_array_elements(numbers) AS entries(item)
    ) ELSE false END
$$;

ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN conversation_id uuid,
    ADD COLUMN display_question varchar(300),
    ADD COLUMN display_content varchar(2000),
    ADD COLUMN clarify_options varchar(7)[],
    ADD COLUMN model_projection jsonb,
    ADD COLUMN history_source_id uuid,
    ADD COLUMN fixed_selection boolean NOT NULL DEFAULT false,
    ADD COLUMN is_clarification_reply boolean NOT NULL DEFAULT false,
    DROP CONSTRAINT assistant_chat_engine_state,
    ADD CONSTRAINT assistant_chat_engine_state CHECK (
        (engine='REGEX' AND status IN ('PENDING','SUCCEEDED','FAILED','CLARIFY')
         AND loop_role IS NULL AND loop_as_of_date IS NULL AND loop_retry_cipher IS NULL
         AND ((status IN ('PENDING','CLARIFY') AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
           OR (status IN ('SUCCEEDED','FAILED') AND bill_month IS NOT NULL AND as_of_date IS NOT NULL)))
        OR (engine='LOOP' AND status IN ('SUBMITTED','RUNNING','SUCCEEDED','FAILED','CLARIFY')
            AND loop_role IS NOT NULL AND loop_model_id IS NOT NULL AND loop_catalog_digest IS NOT NULL
            AND loop_model_revision BETWEEN 1 AND 9007199254740991 AND loop_model_revision IS NOT NULL
            AND loop_as_of_date IS NOT NULL
            AND ((loop_last_unpaid_step IS NULL AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
                 OR (loop_last_unpaid_step IS NOT NULL AND bill_month IS NOT NULL AND as_of_date IS NOT NULL))
            AND ((loop_source_month IS NULL AND loop_source_as_of IS NULL AND loop_source_days IS NULL)
                 OR (loop_source_month IS NOT NULL AND loop_source_as_of IS NOT NULL)))),
    ADD CONSTRAINT assistant_demo_session CHECK (
        (conversation_id IS NULL AND display_question IS NULL AND display_content IS NULL
         AND clarify_options IS NULL AND model_projection IS NULL AND history_source_id IS NULL
         AND NOT fixed_selection AND NOT is_clarification_reply)
        OR (conversation_id IS NOT NULL AND engine='LOOP')),
    ADD CONSTRAINT assistant_demo_clarify CHECK (
        (engine<>'LOOP' OR status<>'CLARIFY' OR
            (conversation_id IS NOT NULL AND final_step_count=0 AND loop_last_unpaid_step IS NULL AND loop_failed_unpaid_step IS NULL))
        AND (clarify_options IS NULL OR (status='CLARIFY' AND cardinality(clarify_options)<=10
             AND array_position(clarify_options,NULL) IS NULL
             AND (cardinality(clarify_options)=0 OR array_to_string(clarify_options,',') ~
                '^[0-9]{4}-(0[1-9]|1[0-2])(,[0-9]{4}-(0[1-9]|1[0-2])){0,9}$')))
        AND (NOT is_clarification_reply OR source_turn_id IS NOT NULL)
        AND (NOT fixed_selection OR history_source_id IS NOT NULL)),
    ADD CONSTRAINT assistant_demo_projection CHECK (
        model_projection IS NULL OR (
            loop_last_unpaid_step IS NOT NULL AND jsonb_typeof(model_projection)='object'
            AND char_length(model_projection::text)<=2000
            AND (model_projection - 'billNos')=jsonb_strip_nulls(jsonb_build_object(
                'period',to_char(bill_month,'YYYY-MM'),'feeType','PROPERTY_FEE',
                'asOfDate',as_of_date,'minArrearsDays',min_arrears_days))
            AND (NOT (model_projection ? 'billNos') OR assistant_demo_valid_bill_nos(model_projection->'billNos'))));


CREATE UNIQUE INDEX uq_assistant_demo_active ON assistant_finance_chat_turn
    (tenant_id,community_id,actor_id,conversation_id)
    WHERE conversation_id IS NOT NULL AND status IN ('SUBMITTED','RUNNING');
CREATE UNIQUE INDEX uq_assistant_demo_clarification_reply ON assistant_finance_chat_turn
    (tenant_id,community_id,actor_id,conversation_id,source_turn_id)
    WHERE is_clarification_reply;
GRANT UPDATE (display_content,clarify_options,model_projection)
    ON assistant_finance_chat_turn TO application_role;
