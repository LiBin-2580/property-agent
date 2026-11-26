-- P017-T08 expand phase: admit the union of a staff account's query roles on a single turn.
-- Old application instances do not write loop_roles yet, so NULL stays legal until they drain;
-- readers fall back to ARRAY[loop_role]. A later contract migration can backfill and tighten.
ALTER TABLE assistant_finance_chat_turn
    ADD COLUMN loop_roles text[];

UPDATE assistant_finance_chat_turn
   SET loop_roles = ARRAY[loop_role]
 WHERE loop_role IS NOT NULL AND loop_roles IS NULL;

ALTER TABLE assistant_finance_chat_turn
    ADD CONSTRAINT assistant_chat_loop_roles CHECK (
        loop_roles IS NULL
        OR (loop_role IS NOT NULL
            AND cardinality(loop_roles) BETWEEN 1 AND 3
            AND loop_roles <@ ARRAY['ROLE-001','ROLE-002','ROLE-003']::text[]
            AND loop_role = ANY(loop_roles)));
