ALTER TABLE assistant_chat_conversation
    ADD COLUMN title varchar(80) CHECK (title IS NULL OR (length(btrim(title))>0 AND title !~ '[[:cntrl:]]')),
    ADD COLUMN title_user_set boolean NOT NULL DEFAULT false,
    ADD COLUMN deleted_at timestamptz,
    ADD CONSTRAINT assistant_chat_conversation_title_state CHECK (
        (NOT title_user_set OR title IS NOT NULL)
        AND (deleted_at IS NULL OR (title IS NULL AND NOT title_user_set AND deleted_at>=created_at)));
GRANT UPDATE (title,title_user_set,deleted_at) ON assistant_chat_conversation TO application_role;
GRANT DELETE ON assistant_chat_message TO application_role;
GRANT UPDATE (display_question,history_source_id,fixed_selection,loop_retry_pinned,
              loop_source_month,loop_source_as_of,loop_source_days)
    ON assistant_finance_chat_turn TO application_role;

ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN loop_native_tools boolean NOT NULL DEFAULT false CHECK (NOT loop_native_tools OR engine='LOOP'),
    ADD COLUMN loop_active_tool_no integer CHECK (loop_active_tool_no BETWEEN 1 AND 6),
    ADD COLUMN loop_active_tool_id varchar(64) CHECK (loop_active_tool_id ~ '^[A-Za-z0-9_.-]+$'),
    ADD COLUMN loop_progress_step_count integer NOT NULL DEFAULT 0 CHECK (loop_progress_step_count BETWEEN 0 AND 6),
    ADD COLUMN stream_revision bigint NOT NULL DEFAULT 1 CHECK (stream_revision>=1),
    ADD CONSTRAINT assistant_chat_active_tool CHECK (
        (loop_active_tool_no IS NULL AND loop_active_tool_id IS NULL)
        OR (engine='LOOP' AND status='RUNNING' AND loop_active_tool_id IS NOT NULL
            AND loop_active_tool_no IS NOT NULL AND loop_active_tool_no=loop_progress_step_count+1)),
    DROP CONSTRAINT assistant_chat_engine_state,
    ADD CONSTRAINT assistant_chat_engine_state CHECK (
        (engine='REGEX' AND status IN ('PENDING','SUCCEEDED','FAILED','CLARIFY')
         AND loop_role IS NULL AND loop_as_of_date IS NULL AND loop_retry_cipher IS NULL
         AND ((status IN ('PENDING','CLARIFY') AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
           OR (status IN ('SUCCEEDED','FAILED') AND bill_month IS NOT NULL AND as_of_date IS NOT NULL)))
        OR (engine='LOOP' AND status IN ('SUBMITTED','RUNNING','SUCCEEDED','FAILED','CLARIFY','CANCELLED')
            AND loop_role IS NOT NULL AND loop_model_id IS NOT NULL AND loop_catalog_digest IS NOT NULL
            AND loop_model_revision BETWEEN 1 AND 9007199254740991 AND loop_model_revision IS NOT NULL
            AND loop_as_of_date IS NOT NULL
            AND ((loop_last_unpaid_step IS NULL AND bill_month IS NULL AND as_of_date IS NULL AND min_arrears_days IS NULL)
                 OR (loop_last_unpaid_step IS NOT NULL AND bill_month IS NOT NULL AND as_of_date IS NOT NULL))
            AND ((loop_source_month IS NULL AND loop_source_as_of IS NULL AND loop_source_days IS NULL)
                 OR (loop_source_month IS NOT NULL AND loop_source_as_of IS NOT NULL))));

UPDATE assistant_finance_chat_turn t SET loop_progress_step_count=progress.steps
FROM (SELECT turn_id,count(*)::integer AS steps FROM assistant_chat_step GROUP BY turn_id) AS progress
WHERE t.turn_id=progress.turn_id;

GRANT UPDATE (loop_active_tool_no,loop_active_tool_id,loop_progress_step_count)
    ON assistant_finance_chat_turn TO application_role;

CREATE FUNCTION assistant_chat_bump_stream_revision() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF (NEW.status,NEW.loop_model_calls,NEW.loop_progress_step_count,NEW.loop_active_tool_no,NEW.loop_active_tool_id)
       IS DISTINCT FROM
       (OLD.status,OLD.loop_model_calls,OLD.loop_progress_step_count,OLD.loop_active_tool_no,OLD.loop_active_tool_id) THEN
        NEW.stream_revision := OLD.stream_revision+1;
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER tr_assistant_chat_stream_revision
BEFORE UPDATE OF status,loop_model_calls,loop_progress_step_count,loop_active_tool_no,loop_active_tool_id
ON assistant_finance_chat_turn FOR EACH ROW EXECUTE FUNCTION assistant_chat_bump_stream_revision();
