-- V24_1: Remove business_key from agent_control
-- Pause idempotency uses idempotency_record, not business_key column.

DROP INDEX IF EXISTS uq_agent_control_business_key;
ALTER TABLE agent_control DROP COLUMN IF EXISTS business_key;
