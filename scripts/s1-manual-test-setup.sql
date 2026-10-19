-- 27.d-S1 人工/接口验收样本（可重复执行）
--
-- 用法（仓库根目录）：
--   docker exec -i property-agent-db psql -U postgres -d property_app \
--     < scripts/s1-manual-test-setup.sql
--   temp/P016-B05-27d-S1/manual-test-setup.sql 是同一脚本的便捷入口。
--
-- 安全边界：
--   1. 所有删除都同时受 tenant + community + 显式 `S1-TEST-%` 命名空间约束；
--   2. 只删除由本命名空间账单派生的任务、提醒、批次项、审批和缴费承诺；
--   3. 不删除 conversation/message（message 有不可变触发器），也不删除演示账单
--      BILL-202603-004 及其任务/提醒/审批；
--   4. 不使用 TRUNCATE、CASCADE 或无界 DELETE；
--   5. 脚本末尾用删除前后快照断言非 S1 测试数据行数未变化，失败即回滚。
--
-- 可重复执行：
--   - S1-TEST-1..4 使用固定 ID，每次先清理再创建；
--   - 首次建会话场景使用固定业主 + 每次运行新建房屋，避免复用上一轮专用会话，
--     从而稳定验证“专用会话数量 0 → 1”；
--   - 专用会话与历史消息保留（不可变），仅把固定测试业主的会话状态重置为可发送。

\set ON_ERROR_STOP on

BEGIN;

DO $$
DECLARE
  v_tenant uuid := '11111111-1111-1111-1111-111111111111';
  v_community uuid := '22222222-2222-2222-2222-222222222222';
  v_building uuid := 'dddddddd-0000-0000-0000-000000000001';

  -- 既有演示业主“赵六”，用于复用/重激活/人工待处理场景。
  v_owner uuid := 'cccccccc-0000-0000-0000-000000000004';
  v_unit uuid := 'eeeeeeee-0000-0000-0000-000000000004';

  -- 首次自动建会话专用：固定业主，每次运行新建房屋与账单。
  v_new_contact uuid := '5a1e0000-0000-4000-8000-000000000001';
  v_new_owner uuid := '5a1e0000-0000-4000-8000-000000000002';
  v_new_phone text := '13900001199';
  -- 与 demo Owner@2026 相同的 Argon2id 摘要（仅用于本地隔离演示库）。
  v_new_password text := '$argon2id$v=19$m=16384,t=2,p=1$xAYhitpKl3709d+lnBbfRA$UogkjNFodalHcXCAhXHl2NGQjmPgFAK6mb2jgsbwPPg';

  v_suffix text := to_char(clock_timestamp(), 'YYMMDDHH24MISS') || '-'
      || substr(md5(random()::text), 1, 4);
  v_today date := (now() AT TIME ZONE 'Asia/Shanghai')::date;

  v_new_unit uuid := gen_random_uuid();
  v_new_binding uuid := gen_random_uuid();
  v_new_contact_unit uuid := gen_random_uuid();
  v_new_bill uuid := gen_random_uuid();
  v_new_task uuid := gen_random_uuid();
  v_d30_bill uuid := gen_random_uuid();
  v_d30_task uuid := gen_random_uuid();

  v_deleted int;
  v_guard record;
  i int;
BEGIN
  -- ---------- 0. 前置归属校验：任一不满足立即回滚，避免误删 ----------
  IF NOT EXISTS (SELECT 1 FROM tenant WHERE id = v_tenant) THEN
    RAISE EXCEPTION 'S1 setup aborted: tenant % not found', v_tenant;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM community WHERE id = v_community AND tenant_id = v_tenant) THEN
    RAISE EXCEPTION 'S1 setup aborted: community % not in tenant %', v_community, v_tenant;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM property_unit
                 WHERE id = v_unit AND tenant_id = v_tenant AND community_id = v_community) THEN
    RAISE EXCEPTION 'S1 setup aborted: unit % not in tenant/community', v_unit;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM owner_account
                 WHERE id = v_owner AND tenant_id = v_tenant AND community_id = v_community) THEN
    RAISE EXCEPTION 'S1 setup aborted: owner % not in tenant/community', v_owner;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM property_owner_binding
                 WHERE tenant_id = v_tenant AND community_id = v_community
                   AND unit_id = v_unit AND owner_account_id = v_owner
                   AND effective_to IS NULL) THEN
    RAISE EXCEPTION 'S1 setup aborted: owner % has no active binding to unit %', v_owner, v_unit;
  END IF;
  -- 演示房屋上的真实争议不应由测试脚本删除；存在时直接中止，避免后续批次全部跳过。
  IF EXISTS (SELECT 1 FROM service_dispute
             WHERE tenant_id = v_tenant AND community_id = v_community
               AND unit_id = v_unit AND status = 'OPEN') THEN
    RAISE EXCEPTION 'S1 setup aborted: open dispute exists on demo unit %; close it or use an isolated database', v_unit;
  END IF;

  -- ---------- 1. 圈定 S1 测试数据（tenant + community + 命名空间 + 测试房屋） ----------
  CREATE TEMP TABLE s1_bills ON COMMIT DROP AS
    SELECT b.id
    FROM bill b
    WHERE b.tenant_id = v_tenant
      AND b.community_id = v_community
      AND (b.unit_id = v_unit
           OR EXISTS (SELECT 1 FROM property_unit pu
                      WHERE pu.id = b.unit_id
                        AND pu.tenant_id = v_tenant
                        AND pu.community_id = v_community
                        AND pu.name LIKE 'S1-NEW-%'))
      AND b.no LIKE 'S1-TEST-%';

  CREATE TEMP TABLE s1_tasks ON COMMIT DROP AS
    SELECT ct.id
    FROM collection_task ct
    WHERE ct.tenant_id = v_tenant
      AND ct.community_id = v_community
      AND ct.bill_id IN (SELECT id FROM s1_bills);

  -- 仅圈定“所有批次项都属于 S1 测试任务”的批次；空批次不在圈定范围内。
  CREATE TEMP TABLE s1_batches ON COMMIT DROP AS
    SELECT b.id
    FROM collection_reminder_batch b
    WHERE b.tenant_id = v_tenant
      AND b.community_id = v_community
      AND EXISTS (SELECT 1 FROM collection_reminder_batch_item i
                  WHERE i.tenant_id = b.tenant_id AND i.community_id = b.community_id
                    AND i.batch_id = b.id AND i.task_id IN (SELECT id FROM s1_tasks))
      AND NOT EXISTS (SELECT 1 FROM collection_reminder_batch_item i
                      WHERE i.tenant_id = b.tenant_id AND i.community_id = b.community_id
                        AND i.batch_id = b.id AND i.task_id NOT IN (SELECT id FROM s1_tasks));

  -- 仅圈定“全部缴费分配都落在 S1 账单”的缴费记录；混合缴费保留，只清理其测试分配。
  CREATE TEMP TABLE s1_payments ON COMMIT DROP AS
    SELECT p.id
    FROM payment p
    WHERE p.tenant_id = v_tenant
      AND p.community_id = v_community
      AND EXISTS (SELECT 1 FROM payment_allocation a
                  WHERE a.payment_id = p.id AND a.bill_id IN (SELECT id FROM s1_bills))
      AND NOT EXISTS (SELECT 1 FROM payment_allocation a
                      WHERE a.payment_id = p.id AND a.bill_id NOT IN (SELECT id FROM s1_bills))
      AND NOT EXISTS (SELECT 1 FROM payment_adjustment x
                      WHERE x.payment_id = p.id AND x.bill_id NOT IN (SELECT id FROM s1_bills));

  -- 每次运行新建的 S1-NEW-* 房屋只承载测试数据，可直接清理其争议。
  CREATE TEMP TABLE s1_test_units ON COMMIT DROP AS
    SELECT pu.id
    FROM property_unit pu
    WHERE pu.tenant_id = v_tenant
      AND pu.community_id = v_community
      AND pu.name LIKE 'S1-NEW-%';

  -- ---------- 2. 删除前快照：非 S1 测试数据行数 ----------
  CREATE TEMP TABLE s1_guard_before ON COMMIT DROP AS
    SELECT
      (SELECT count(*) FROM bill
        WHERE tenant_id = v_tenant AND community_id = v_community
          AND no NOT LIKE 'S1-TEST-%') AS bills,
      (SELECT count(*) FROM collection_task ct
        WHERE ct.tenant_id = v_tenant AND ct.community_id = v_community
          AND NOT EXISTS (SELECT 1 FROM s1_tasks t WHERE t.id = ct.id)) AS tasks,
      (SELECT count(*) FROM collection_reminder_batch b
        WHERE b.tenant_id = v_tenant AND b.community_id = v_community
          AND NOT EXISTS (SELECT 1 FROM s1_batches x WHERE x.id = b.id)) AS batches,
      (SELECT count(*) FROM collection_reminder r
        WHERE r.tenant_id = v_tenant AND r.community_id = v_community
          AND r.collection_task_id NOT IN (SELECT id FROM s1_tasks)) AS reminders,
      (SELECT count(*) FROM approval_request a
        WHERE a.tenant_id = v_tenant AND a.community_id = v_community
          AND (a.target_type <> 'collectionTask'
               OR a.target_id NOT IN (SELECT id FROM s1_tasks))) AS approvals,
      (SELECT count(*) FROM payment p
        WHERE p.tenant_id = v_tenant AND p.community_id = v_community
          AND NOT EXISTS (SELECT 1 FROM s1_payments x WHERE x.id = p.id)) AS payments,
      (SELECT count(*) FROM payment_allocation a
        WHERE a.tenant_id = v_tenant AND a.community_id = v_community
          AND a.bill_id NOT IN (SELECT id FROM s1_bills)) AS allocations,
      (SELECT count(*) FROM payment_adjustment x
        WHERE x.tenant_id = v_tenant AND x.community_id = v_community
          AND x.bill_id NOT IN (SELECT id FROM s1_bills)) AS adjustments,
      (SELECT count(*) FROM service_dispute d
        WHERE d.tenant_id = v_tenant AND d.community_id = v_community
          AND d.unit_id NOT IN (SELECT id FROM s1_test_units)) AS disputes,
      (SELECT count(*) FROM conversation c
        WHERE c.tenant_id = v_tenant AND c.community_id = v_community) AS conversations,
      (SELECT count(*) FROM message m
        WHERE m.tenant_id = v_tenant AND m.community_id = v_community) AS messages;

  -- ---------- 3. 清理：全部命中 tenant/community + S1 命名空间派生集合 ----------
  DELETE FROM collection_reminder_batch_item i
  WHERE i.tenant_id = v_tenant
    AND i.community_id = v_community
    AND (i.task_id IN (SELECT id FROM s1_tasks)
         OR i.batch_id IN (SELECT id FROM s1_batches));
  GET DIAGNOSTICS v_deleted = ROW_COUNT;
  RAISE NOTICE 'S1 cleanup: deleted % batch items', v_deleted;

  -- 自底向上删除批次，跳过仍被非 S1 子批次引用的父批次。
  LOOP
    DELETE FROM collection_reminder_batch b
    WHERE b.tenant_id = v_tenant
      AND b.community_id = v_community
      AND b.id IN (SELECT id FROM s1_batches)
      AND NOT EXISTS (SELECT 1 FROM collection_reminder_batch c
                      WHERE c.tenant_id = b.tenant_id AND c.community_id = b.community_id
                        AND c.parent_batch_id = b.id);
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    EXIT WHEN v_deleted = 0;
  END LOOP;

  DELETE FROM payment_promise p
  WHERE p.tenant_id = v_tenant
    AND p.community_id = v_community
    AND (p.collection_task_id IN (SELECT id FROM s1_tasks)
         OR p.bill_id IN (SELECT id FROM s1_bills));

  DELETE FROM payment_adjustment x
  WHERE x.tenant_id = v_tenant
    AND x.community_id = v_community
    AND x.bill_id IN (SELECT id FROM s1_bills);

  DELETE FROM payment_allocation a
  WHERE a.tenant_id = v_tenant
    AND a.community_id = v_community
    AND a.bill_id IN (SELECT id FROM s1_bills);

  DELETE FROM payment p
  WHERE p.tenant_id = v_tenant
    AND p.community_id = v_community
    AND p.id IN (SELECT id FROM s1_payments)
    AND NOT EXISTS (SELECT 1 FROM payment_allocation a WHERE a.payment_id = p.id)
    AND NOT EXISTS (SELECT 1 FROM payment_adjustment x WHERE x.payment_id = p.id);

  DELETE FROM service_dispute d
  WHERE d.tenant_id = v_tenant
    AND d.community_id = v_community
    AND d.unit_id IN (SELECT id FROM s1_test_units);

  DELETE FROM collection_reminder r
  WHERE r.tenant_id = v_tenant
    AND r.community_id = v_community
    AND r.collection_task_id IN (SELECT id FROM s1_tasks);

  DELETE FROM approval_request a
  WHERE a.tenant_id = v_tenant
    AND a.community_id = v_community
    AND a.target_type = 'collectionTask'
    AND a.target_id IN (SELECT id FROM s1_tasks);

  DELETE FROM collection_task ct
  WHERE ct.tenant_id = v_tenant
    AND ct.community_id = v_community
    AND ct.id IN (SELECT id FROM s1_tasks);

  DELETE FROM bill b
  WHERE b.tenant_id = v_tenant
    AND b.community_id = v_community
    AND b.id IN (SELECT id FROM s1_bills);

  -- ---------- 4. 删除后快照断言：非 S1 数据行数必须完全一致 ----------
  SELECT
    (SELECT count(*) FROM bill
      WHERE tenant_id = v_tenant AND community_id = v_community
        AND no NOT LIKE 'S1-TEST-%') AS bills,
    (SELECT count(*) FROM collection_task ct
      WHERE ct.tenant_id = v_tenant AND ct.community_id = v_community
        AND NOT EXISTS (SELECT 1 FROM s1_tasks t WHERE t.id = ct.id)) AS tasks,
    (SELECT count(*) FROM collection_reminder_batch b
      WHERE b.tenant_id = v_tenant AND b.community_id = v_community
        AND NOT EXISTS (SELECT 1 FROM s1_batches x WHERE x.id = b.id)) AS batches,
    (SELECT count(*) FROM collection_reminder r
      WHERE r.tenant_id = v_tenant AND r.community_id = v_community
        AND r.collection_task_id NOT IN (SELECT id FROM s1_tasks)) AS reminders,
    (SELECT count(*) FROM approval_request a
      WHERE a.tenant_id = v_tenant AND a.community_id = v_community
        AND (a.target_type <> 'collectionTask'
             OR a.target_id NOT IN (SELECT id FROM s1_tasks))) AS approvals,
    (SELECT count(*) FROM payment p
      WHERE p.tenant_id = v_tenant AND p.community_id = v_community
        AND NOT EXISTS (SELECT 1 FROM s1_payments x WHERE x.id = p.id)) AS payments,
    (SELECT count(*) FROM payment_allocation a
      WHERE a.tenant_id = v_tenant AND a.community_id = v_community
        AND a.bill_id NOT IN (SELECT id FROM s1_bills)) AS allocations,
    (SELECT count(*) FROM payment_adjustment x
      WHERE x.tenant_id = v_tenant AND x.community_id = v_community
        AND x.bill_id NOT IN (SELECT id FROM s1_bills)) AS adjustments,
    (SELECT count(*) FROM service_dispute d
      WHERE d.tenant_id = v_tenant AND d.community_id = v_community
        AND d.unit_id NOT IN (SELECT id FROM s1_test_units)) AS disputes,
    (SELECT count(*) FROM conversation c
      WHERE c.tenant_id = v_tenant AND c.community_id = v_community) AS conversations,
    (SELECT count(*) FROM message m
      WHERE m.tenant_id = v_tenant AND m.community_id = v_community) AS messages
  INTO v_guard;

  IF v_guard.bills <> (SELECT bills FROM s1_guard_before)
     OR v_guard.tasks <> (SELECT tasks FROM s1_guard_before)
     OR v_guard.batches <> (SELECT batches FROM s1_guard_before)
     OR v_guard.reminders <> (SELECT reminders FROM s1_guard_before)
     OR v_guard.approvals <> (SELECT approvals FROM s1_guard_before)
     OR v_guard.payments <> (SELECT payments FROM s1_guard_before)
     OR v_guard.allocations <> (SELECT allocations FROM s1_guard_before)
     OR v_guard.adjustments <> (SELECT adjustments FROM s1_guard_before)
     OR v_guard.disputes <> (SELECT disputes FROM s1_guard_before)
     OR v_guard.conversations <> (SELECT conversations FROM s1_guard_before)
     OR v_guard.messages <> (SELECT messages FROM s1_guard_before) THEN
    RAISE EXCEPTION 'S1 cleanup safety check failed: non-test data changed';
  END IF;

  -- ---------- 5. 复用/重激活场景：只重置固定测试业主的专用会话状态 ----------
  UPDATE conversation c
  SET status = 'WAITING_OWNER',
      processing_state = 'RESULT',
      updated_at = now(),
      version = version + 1
  WHERE c.tenant_id = v_tenant
    AND c.community_id = v_community
    AND c.owner_account_id = v_owner
    AND c.unit_id = v_unit
    AND c.source = 'COLLECTION_REMINDER';

  -- ---------- 6. S1-TEST-1..4：固定 ID，便于复用/重激活/人工待处理场景 ----------
  FOR i IN 1..4 LOOP
    INSERT INTO bill (id, tenant_id, community_id, unit_id, no, fee_type, amount, paid_amount,
                      unpaid_amount, period_start, period_end, due_date, status, confirmed_at, version)
    VALUES (('5a1e0000-0000-4000-8000-00000000001' || i)::uuid,
            v_tenant, v_community, v_unit, 'S1-TEST-' || i, 'PROPERTY_FEE',
            300 + i, 0, 300 + i,
            v_today - (60 + i * 31), v_today - (60 + i * 31) + 29, v_today - (i + 1),
            'CONFIRMED_UNPAID', now(), 0);

    INSERT INTO collection_task (id, tenant_id, community_id, bill_id, unit_id, owner_account_id,
                                 status, current_stage, version)
    VALUES (('5a1e0000-0000-4000-8000-00000000002' || i)::uuid,
            v_tenant, v_community,
            ('5a1e0000-0000-4000-8000-00000000001' || i)::uuid,
            v_unit, v_owner, 'ACTIVE', 0, 0);
  END LOOP;

  -- ---------- 7. 首次自动建会话：固定业主 + 本次运行新房屋 ----------
  INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)
  VALUES (v_new_contact, v_tenant, v_community, 'S1首次建会话业主', v_new_phone, 0)
  ON CONFLICT (id) DO NOTHING;

  INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone, password_hash, status, version)
  VALUES (v_new_owner, v_tenant, v_community, v_new_contact, v_new_phone, v_new_password, 'ACTIVE', 0)
  ON CONFLICT (id) DO NOTHING;

  -- 若上一轮测试停用了该账号，恢复为可登录状态（仅限固定测试业主）。
  UPDATE owner_account
  SET status = 'ACTIVE', password_hash = v_new_password, updated_at = now()
  WHERE id = v_new_owner AND tenant_id = v_tenant AND community_id = v_community;

  INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)
  VALUES (v_new_unit, v_tenant, v_community, v_building, 'S1-NEW-' || v_suffix, 88.00, 0);

  INSERT INTO owner_contact_unit (id, tenant_id, community_id, contact_id, unit_id)
  VALUES (v_new_contact_unit, v_tenant, v_community, v_new_contact, v_new_unit);

  INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id, owner_account_id,
                                      is_primary_payer, effective_from, version)
  VALUES (v_new_binding, v_tenant, v_community, v_new_unit, v_new_owner, true, '2024-01-01', 0);

  INSERT INTO bill (id, tenant_id, community_id, unit_id, no, fee_type, amount, paid_amount,
                    unpaid_amount, period_start, period_end, due_date, status, confirmed_at, version)
  VALUES (v_new_bill, v_tenant, v_community, v_new_unit, 'S1-TEST-NEW-' || v_suffix,
          'PROPERTY_FEE', 500.00, 0, 500.00,
          v_today - 60, v_today - 31, v_today - 2, 'CONFIRMED_UNPAID', now(), 0);

  INSERT INTO collection_task (id, tenant_id, community_id, bill_id, unit_id, owner_account_id,
                               status, current_stage, version)
  VALUES (v_new_task, v_tenant, v_community, v_new_bill, v_new_unit, v_new_owner, 'ACTIVE', 0, 0);

  -- ---------- 8. D30 审批场景：使用独立测试账单，不触碰演示账单 ----------
  INSERT INTO bill (id, tenant_id, community_id, unit_id, no, fee_type, amount, paid_amount,
                    unpaid_amount, period_start, period_end, due_date, status, confirmed_at, version)
  VALUES (v_d30_bill, v_tenant, v_community, v_unit, 'S1-TEST-D30-' || v_suffix,
          'PROPERTY_FEE', 600.00, 0, 600.00,
          v_today - 120, v_today - 61, v_today - 31, 'CONFIRMED_UNPAID', now(), 0);

  INSERT INTO collection_task (id, tenant_id, community_id, bill_id, unit_id, owner_account_id,
                               status, current_stage, version)
  VALUES (v_d30_task, v_tenant, v_community, v_d30_bill, v_unit, v_owner, 'ACTIVE', 0, 0);

  RAISE NOTICE 'S1 setup done: suffix=%, newUnit=%, newTask=%, d30Task=%',
      v_suffix, v_new_unit, v_new_task, v_d30_task;
END $$;

COMMIT;

-- ---------- 9. 核对：本次运行创建的 S1 测试任务 ----------
SELECT b.no,
       b.amount,
       b.due_date,
       ct.id AS task_id,
       ct.unit_id,
       ct.owner_account_id
FROM collection_task ct
JOIN bill b ON b.id = ct.bill_id
WHERE b.tenant_id = '11111111-1111-1111-1111-111111111111'
  AND b.community_id = '22222222-2222-2222-2222-222222222222'
  AND b.no LIKE 'S1-TEST-%'
ORDER BY b.no;
