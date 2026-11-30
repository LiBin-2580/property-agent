-- =====================================================================
-- 演示种子数据（增量补充）
-- 用途：在 scripts/seed-demo.sql 之后执行，让管理端和业主端页面显示更饱满。
-- 特性：只追加、不 TRUNCATE、固定主键 + ON CONFLICT DO NOTHING，可重复执行。
-- 覆盖：楼栋/房屋/业主、近 5 个月账单与缴费、工单、客服会话、
--       催缴任务/提醒/承诺/争议、知识库、维修技能、待审批事项。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 追加楼栋、房屋、业主（10 户 -> 24 户）
-- ---------------------------------------------------------------------
INSERT INTO building (id, tenant_id, community_id, name, code)
VALUES
    ('dddddddd-0000-0000-0000-000000000003', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '3号楼', 'B003'),
    ('dddddddd-0000-0000-0000-000000000004', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '4号楼', 'B004')
ON CONFLICT DO NOTHING;

INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)
VALUES
    ('eeeeeeee-0000-0000-0000-000000000011', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '301', 82.00, 0),
    ('eeeeeeee-0000-0000-0000-000000000012', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '302', 95.50, 0),
    ('eeeeeeee-0000-0000-0000-000000000013', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '303', 76.00, 0),
    ('eeeeeeee-0000-0000-0000-000000000014', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '304', 108.00, 0),
    ('eeeeeeee-0000-0000-0000-000000000015', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '305', 88.80, 0),
    ('eeeeeeee-0000-0000-0000-000000000016', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '306', 120.00, 0),
    ('eeeeeeee-0000-0000-0000-000000000017', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000003', '307', 70.50, 0),
    ('eeeeeeee-0000-0000-0000-000000000018', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '401', 92.00, 0),
    ('eeeeeeee-0000-0000-0000-000000000019', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '402', 86.40, 0),
    ('eeeeeeee-0000-0000-0000-000000000020', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '403', 99.90, 0),
    ('eeeeeeee-0000-0000-0000-000000000021', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '404', 74.60, 0),
    ('eeeeeeee-0000-0000-0000-000000000022', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '405', 112.30, 0),
    ('eeeeeeee-0000-0000-0000-000000000023', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '406', 83.70, 0),
    ('eeeeeeee-0000-0000-0000-000000000024', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'dddddddd-0000-0000-0000-000000000004', '407', 105.20, 0)
ON CONFLICT DO NOTHING;

INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)
VALUES
    ('bbbbbbbb-0000-0000-0000-000000000011', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '陈志强', '13900001121', 0),
    ('bbbbbbbb-0000-0000-0000-000000000012', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '林晓梅', '13900001122', 0),
    ('bbbbbbbb-0000-0000-0000-000000000013', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '黄建国', '13900001123', 0),
    ('bbbbbbbb-0000-0000-0000-000000000014', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '周敏', '13900001124', 0),
    ('bbbbbbbb-0000-0000-0000-000000000015', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '吴磊', '13900001125', 0),
    ('bbbbbbbb-0000-0000-0000-000000000016', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '徐静', '13900001126', 0),
    ('bbbbbbbb-0000-0000-0000-000000000017', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '孙浩', '13900001127', 0),
    ('bbbbbbbb-0000-0000-0000-000000000018', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '马丽', '13900001128', 0),
    ('bbbbbbbb-0000-0000-0000-000000000019', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '朱鹏', '13900001129', 0),
    ('bbbbbbbb-0000-0000-0000-000000000020', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '胡芳', '13900001130', 0),
    ('bbbbbbbb-0000-0000-0000-000000000021', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '郭涛', '13900001131', 0),
    ('bbbbbbbb-0000-0000-0000-000000000022', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '何雪', '13900001132', 0),
    ('bbbbbbbb-0000-0000-0000-000000000023', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '高翔', '13900001133', 0),
    ('bbbbbbbb-0000-0000-0000-000000000024', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', '罗婷', '13900001134', 0)
ON CONFLICT DO NOTHING;

INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone, password_hash, status, version)
SELECT
    ('cccccccc-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    '11111111-1111-1111-1111-111111111111',
    '22222222-2222-2222-2222-222222222222',
    ('bbbbbbbb-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    '1390000' || lpad((1110 + n)::text, 4, '0'),
    '$argon2id$v=19$m=16384,t=2,p=1$xAYhitpKl3709d+lnBbfRA$UogkjNFodalHcXCAhXHl2NGQjmPgFAK6mb2jgsbwPPg',
    'ACTIVE',
    0
FROM generate_series(11, 24) AS n
ON CONFLICT DO NOTHING;

INSERT INTO owner_contact_unit (id, tenant_id, community_id, contact_id, unit_id)
SELECT
    ('ffffffff-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    '11111111-1111-1111-1111-111111111111',
    '22222222-2222-2222-2222-222222222222',
    ('bbbbbbbb-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    ('eeeeeeee-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid
FROM generate_series(11, 24) AS n
ON CONFLICT DO NOTHING;

INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id, owner_account_id, is_primary_payer, effective_from, version)
SELECT
    ('aaaaaaaa-1000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    '11111111-1111-1111-1111-111111111111',
    '22222222-2222-2222-2222-222222222222',
    ('eeeeeeee-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    ('cccccccc-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid,
    true,
    '2024-01-01',
    0
FROM generate_series(11, 24) AS n
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------
-- 2. 追加维修人员与技能档案（让技能派单页面有可选项）
-- ---------------------------------------------------------------------
INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, password_hash, status, version)
VALUES
    ('aaaaaaaa-0000-0000-0000-000000000017', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'demo-repair2', '王强', '$argon2id$v=19$m=16384,t=2,p=1$xv64xROhqL/ZhsVY1KxqsA$omuQGdYcP66lwRWz4cclbCbsGpoRIa+VpAfdr9xU2Gc', 'ACTIVE', 0),
    ('aaaaaaaa-0000-0000-0000-000000000018', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'demo-repair3', '李伟', '$argon2id$v=19$m=16384,t=2,p=1$xv64xROhqL/ZhsVY1KxqsA$omuQGdYcP66lwRWz4cclbCbsGpoRIa+VpAfdr9xU2Gc', 'ACTIVE', 0)
ON CONFLICT DO NOTHING;

INSERT INTO role_assignment (id, account_id, tenant_id, role)
VALUES
    ('aaaaaaaa-0000-0000-0000-000000000019', 'aaaaaaaa-0000-0000-0000-000000000017', '11111111-1111-1111-1111-111111111111', 'ROLE-004'),
    ('aaaaaaaa-0000-0000-0000-000000000020', 'aaaaaaaa-0000-0000-0000-000000000018', '11111111-1111-1111-1111-111111111111', 'ROLE-004')
ON CONFLICT DO NOTHING;

INSERT INTO repairer_skill_profile (tenant_id, community_id, account_id, primary_skill, secondary_skills, on_duty, max_active_orders)
VALUES
    ('11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-0000-0000-0000-000000000015', 'LOCK_HARDWARE', ARRAY['PLUMBING', 'GENERAL'], true, 5),
    ('11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-0000-0000-0000-000000000017', 'PLUMBING', ARRAY['ELECTRICAL'], true, 4),
    ('11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-0000-0000-0000-000000000018', 'ELECTRICAL', ARRAY['PUBLIC_FACILITY', 'GENERAL'], true, 6)
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------
-- 3. 近 5 个月账单与缴费（24 户 x 2026-07 至 2026-11）
-- ---------------------------------------------------------------------
DO $$
DECLARE
    u INT;
    m INT;
    uid UUID;
    area NUMERIC;
    amt NUMERIC;
    st TEXT;
    paid NUMERIC;
    arrears INT;
    period_start DATE;
    period_end DATE;
    due DATE;
    bill_uuid UUID;
    payment_uuid UUID;
    alloc_uuid UUID;
    method TEXT;
BEGIN
    FOR u IN 1..24 LOOP
        uid := ('eeeeeeee-0000-0000-0000-' || lpad(u::text, 12, '0'))::uuid;
        SELECT p.area INTO area FROM property_unit p WHERE p.id = uid;
        FOR m IN 7..11 LOOP
            amt := round(area * 2.5, 2);
            period_start := make_date(2026, m, 1);
            period_end := (period_start + interval '1 month - 1 day')::date;
            due := (period_start + interval '1 month 14 days')::date;

            IF m <= 8 THEN
                st := 'PAID';
            ELSIF m = 9 THEN
                IF u % 6 = 0 THEN st := 'CONFIRMED_UNPAID';
                ELSIF u % 6 = 1 THEN st := 'PARTIALLY_PAID';
                ELSE st := 'PAID'; END IF;
            ELSIF m = 10 THEN
                IF u % 3 = 0 THEN st := 'CONFIRMED_UNPAID';
                ELSIF u % 3 = 1 THEN st := 'PARTIALLY_PAID';
                ELSE st := 'PAID'; END IF;
            ELSE
                st := 'CONFIRMED_UNPAID';
            END IF;

            IF st = 'PAID' THEN paid := amt;
            ELSIF st = 'PARTIALLY_PAID' THEN paid := round(amt * 0.4, 2);
            ELSE paid := 0; END IF;

            arrears := CASE WHEN st = 'PAID' THEN 0 ELSE GREATEST(0, (DATE '2026-11-30' - due)) END;

            bill_uuid := ('aaaaaaaa-3001-0000-0000-' || lpad((u * 100 + m)::text, 12, '0'))::uuid;
            INSERT INTO bill (id, tenant_id, community_id, unit_id, no, fee_type, amount, paid_amount, unpaid_amount,
                              period_start, period_end, due_date, status, arrears_days, version, created_at, updated_at)
            VALUES (bill_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', uid,
                    format('BILL-2026%s-%s', lpad(m::text, 2, '0'), lpad(u::text, 3, '0')),
                    'PROPERTY_FEE', amt, paid, amt - paid, period_start, period_end, due, st, arrears, 0,
                    (period_start::timestamp + time '08:00') AT TIME ZONE 'Asia/Shanghai',
                    (period_start::timestamp + time '08:00') AT TIME ZONE 'Asia/Shanghai')
            ON CONFLICT DO NOTHING;

            IF paid > 0 THEN
                method := CASE u % 4 WHEN 0 THEN 'CASH' WHEN 1 THEN 'BANK_TRANSFER' WHEN 2 THEN 'WECHAT' ELSE 'ALIPAY' END;
                payment_uuid := ('aaaaaaaa-4001-0000-0000-' || lpad((u * 100 + m)::text, 12, '0'))::uuid;
                alloc_uuid := ('aaaaaaaa-4101-0000-0000-' || lpad((u * 100 + m)::text, 12, '0'))::uuid;
                INSERT INTO payment (id, tenant_id, community_id, amount, paid_at, method, operator_id, version)
                VALUES (payment_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                        paid, ((due - 2)::timestamp + time '10:00') AT TIME ZONE 'Asia/Shanghai', method,
                        'aaaaaaaa-0000-0000-0000-000000000013', 0)
                ON CONFLICT DO NOTHING;
                INSERT INTO payment_allocation (id, tenant_id, community_id, payment_id, bill_id, amount)
                VALUES (alloc_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                        payment_uuid, bill_uuid, paid)
                ON CONFLICT DO NOTHING;
            END IF;
        END LOOP;
    END LOOP;
END $$;

-- ---------------------------------------------------------------------
-- 4. 追加报修工单、派单记录与时间线（15 条）
-- ---------------------------------------------------------------------
INSERT INTO work_order (id, tenant_id, community_id, unit_id, no, category, description, contact_phone,
    status, risk_level, recommended_repairer_id, recommendation_reason, classification_confidence,
    l3_reason, classified_at, expected_completion_at, assigned_repairer_id, completed_at,
    reject_reason, owner_feedback, owner_feedback_satisfied, closed_without_owner_confirmation,
    cancel_requested, cancel_request_reason, version, created_at, updated_at)
VALUES
    ('aaaaaaaa-5000-0000-0000-000000000006', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000011', 'WO-20261130-006', '门锁维修', '入户门锁芯卡顿，钥匙无法反锁', '13900001121', 'PENDING_ASSIGNMENT', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000015', '具备门锁门禁专长且在岗', 0.94, NULL, '2026-11-30 08:45:00+08', NULL, NULL, NULL, NULL, NULL, NULL, false, false, NULL, 0, '2026-11-30 08:40:00+08', '2026-11-30 08:45:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000007', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000012', 'WO-20261129-007', '水管维修', '厨房下水道返味严重，疑似存水弯破损', '13900001122', 'PENDING_ASSIGNMENT', 'EMERGENCY', 'aaaaaaaa-0000-0000-0000-000000000017', '水管维修专长且在岗', 0.91, NULL, '2026-11-29 19:12:00+08', NULL, NULL, NULL, NULL, NULL, NULL, false, false, NULL, 0, '2026-11-29 19:10:00+08', '2026-11-29 19:12:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000008', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000018', 'WO-20261129-008', '电路维修', '玄关插座频繁跳闸，影响冰箱使用', '13900001128', 'PENDING_ASSIGNMENT', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000018', '电路专长且负荷允许', 0.89, NULL, '2026-11-29 10:25:00+08', NULL, NULL, NULL, NULL, NULL, NULL, false, false, NULL, 0, '2026-11-29 10:20:00+08', '2026-11-29 10:25:00+08'),

    ('aaaaaaaa-5000-0000-0000-000000000009', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000013', 'WO-20261128-009', '空调维修', '空调外机运行异响，制冷效果下降', '13900001123', 'PENDING_ACCEPTANCE', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000017', '综合维修能力匹配', 0.86, NULL, '2026-11-28 14:05:00+08', '2026-12-01 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000017', NULL, NULL, NULL, NULL, false, false, NULL, 1, '2026-11-28 14:00:00+08', '2026-11-28 14:10:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000010', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000014', 'WO-20261127-010', '公共设施', '楼道感应灯不亮，夜间出行不便', '13900001124', 'PENDING_ACCEPTANCE', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000018', '公共设施专长匹配', 0.9, NULL, '2026-11-27 09:40:00+08', '2026-11-30 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000018', NULL, NULL, NULL, NULL, false, false, NULL, 1, '2026-11-27 09:30:00+08', '2026-11-27 09:45:00+08'),

    ('aaaaaaaa-5000-0000-0000-000000000011', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000015', 'WO-20261126-011', '门锁维修', '门禁刷卡失灵，需要检查读卡器', '13900001125', 'IN_PROGRESS', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000015', '门锁门禁专长匹配', 0.93, NULL, '2026-11-26 16:25:00+08', '2026-11-30 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000015', NULL, NULL, NULL, NULL, false, false, NULL, 2, '2026-11-26 16:20:00+08', '2026-11-26 17:00:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000012', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000016', 'WO-20261125-012', '水管维修', '卫生间角阀渗水，地面有积水', '13900001126', 'IN_PROGRESS', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000017', '水管维修专长匹配', 0.92, NULL, '2026-11-25 11:15:00+08', '2026-11-29 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000017', NULL, NULL, NULL, NULL, false, false, NULL, 2, '2026-11-25 11:10:00+08', '2026-11-25 11:40:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000013', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000019', 'WO-20261124-013', '电路维修', '配电箱有焦糊味，已临时断电', '13900001129', 'IN_PROGRESS', 'EMERGENCY', 'aaaaaaaa-0000-0000-0000-000000000018', '电路专长且紧急工单优先', 0.95, NULL, '2026-11-24 08:20:00+08', '2026-11-27 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000018', NULL, NULL, NULL, NULL, false, false, NULL, 2, '2026-11-24 08:15:00+08', '2026-11-24 08:35:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000014', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000020', 'WO-20261122-014', '装饰装修', '卧室墙面渗水，需要排查外墙', '13900001130', 'IN_PROGRESS', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000017', '综合维修能力匹配', 0.84, NULL, '2026-11-22 13:45:00+08', '2026-11-30 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000017', NULL, NULL, NULL, NULL, false, false, NULL, 2, '2026-11-22 13:40:00+08', '2026-11-22 14:00:00+08'),

    ('aaaaaaaa-5000-0000-0000-000000000015', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000021', 'WO-20261120-015', '空调维修', '空调清洗保养，出风有异味', '13900001131', 'PENDING_INSPECTION', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000018', '综合维修能力匹配', 0.87, NULL, '2026-11-20 09:05:00+08', '2026-11-22 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000018', '2026-11-21 16:00:00+08', NULL, NULL, NULL, false, false, NULL, 3, '2026-11-20 09:00:00+08', '2026-11-21 16:00:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000016', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000022', 'WO-20261119-016', '水管维修', '阳台地漏堵塞，排水缓慢', '13900001132', 'PENDING_INSPECTION', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000017', '水管维修专长匹配', 0.9, NULL, '2026-11-19 15:35:00+08', '2026-11-21 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000017', '2026-11-20 10:30:00+08', NULL, NULL, NULL, false, false, NULL, 3, '2026-11-19 15:30:00+08', '2026-11-20 10:30:00+08'),

    ('aaaaaaaa-5000-0000-0000-000000000017', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000023', 'WO-20261115-017', '门锁维修', '更换入户门锁芯，业主自备锁芯', '13900001133', 'CLOSED', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000015', '门锁门禁专长匹配', 0.94, NULL, '2026-11-15 10:05:00+08', '2026-11-16 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000015', '2026-11-16 14:00:00+08', NULL, '维修师傅准时，更换后使用正常', true, false, false, NULL, 4, '2026-11-15 10:00:00+08', '2026-11-16 15:00:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000018', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000024', 'WO-20261112-018', '电路维修', '更换客厅开关面板，解决接触不良', '13900001134', 'CLOSED', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000018', '电路专长匹配', 0.91, NULL, '2026-11-12 09:35:00+08', '2026-11-13 18:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000018', '2026-11-13 11:00:00+08', NULL, '处理及时，已恢复正常', true, true, false, NULL, 4, '2026-11-12 09:20:00+08', '2026-11-13 12:00:00+08'),

    ('aaaaaaaa-5000-0000-0000-000000000019', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000017', 'WO-20261129-019', '空调维修', '空调外机移机，需要高空作业', '13900001127', 'REJECTED', 'NORMAL', 'aaaaaaaa-0000-0000-0000-000000000017', '综合维修能力匹配', 0.82, NULL, '2026-11-29 11:05:00+08', NULL, 'aaaaaaaa-0000-0000-0000-000000000017', NULL, '当前无高空作业资质，已退回经理改派', NULL, NULL, false, false, NULL, 1, '2026-11-29 11:00:00+08', '2026-11-29 11:30:00+08'),
    ('aaaaaaaa-5000-0000-0000-000000000020', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'eeeeeeee-0000-0000-0000-000000000010', 'WO-20261130-020', '其他', '业主误报，实际为邻居装修噪音', '13900001120', 'CANCELLED', 'NORMAL', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, false, true, '误报，业主主动取消', 1, '2026-11-30 07:50:00+08', '2026-11-30 08:10:00+08')
ON CONFLICT DO NOTHING;

INSERT INTO work_order_assignment (id, tenant_id, community_id, work_order_id, repairer_id,
    assigned_by_type, assigned_by, reason, assigned_at, status, accepted_at, rejected_at, reject_reason)
VALUES
    ('aaaaaaaa-5200-0000-0000-000000000009', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000009', 'aaaaaaaa-0000-0000-0000-000000000017', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '空调综合维修技能匹配', '2026-11-28 14:10:00+08', 'ASSIGNED', NULL, NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000010', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000010', 'aaaaaaaa-0000-0000-0000-000000000018', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '公共设施维修技能匹配', '2026-11-27 09:45:00+08', 'ASSIGNED', NULL, NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000011', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000011', 'aaaaaaaa-0000-0000-0000-000000000015', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '门锁门禁专长匹配', '2026-11-26 16:30:00+08', 'ACCEPTED', '2026-11-26 17:00:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000012', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000012', 'aaaaaaaa-0000-0000-0000-000000000017', 'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001', '经理人工指派水管维修', '2026-11-25 11:20:00+08', 'ACCEPTED', '2026-11-25 11:40:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000013', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000013', 'aaaaaaaa-0000-0000-0000-000000000018', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '紧急电路工单优先派单', '2026-11-24 08:20:00+08', 'ACCEPTED', '2026-11-24 08:35:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000014', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000014', 'aaaaaaaa-0000-0000-0000-000000000017', 'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001', '墙面渗水排查，人工指派', '2026-11-22 13:50:00+08', 'ACCEPTED', '2026-11-22 14:00:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000015', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000015', 'aaaaaaaa-0000-0000-0000-000000000018', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '空调保养技能匹配', '2026-11-20 09:10:00+08', 'ACCEPTED', '2026-11-20 09:20:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000016', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000016', 'aaaaaaaa-0000-0000-0000-000000000017', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '水管疏通技能匹配', '2026-11-19 15:35:00+08', 'ACCEPTED', '2026-11-19 15:45:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000017', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000017', 'aaaaaaaa-0000-0000-0000-000000000015', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '门锁更换技能匹配', '2026-11-15 10:15:00+08', 'ACCEPTED', '2026-11-15 10:30:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000018', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000018', 'aaaaaaaa-0000-0000-0000-000000000018', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '电路维修技能匹配', '2026-11-12 09:30:00+08', 'ACCEPTED', '2026-11-12 09:40:00+08', NULL, NULL),
    ('aaaaaaaa-5200-0000-0000-000000000019', '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'aaaaaaaa-5000-0000-0000-000000000019', 'aaaaaaaa-0000-0000-0000-000000000017', 'AGENT', 'aaaaaaaa-0000-0000-0000-000000000001', '空调移机自动派单', '2026-11-29 11:10:00+08', 'REJECTED', NULL, '2026-11-29 11:30:00+08', '当前无高空作业资质，已退回经理改派')
ON CONFLICT DO NOTHING;

WITH e(seq, wo, action, from_state, to_state, actor_type, actor_id, actor_name, comment, occurred_at) AS (
    VALUES
    (5,  'aaaaaaaa-5000-0000-0000-000000000006', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '业主通过小程序提交报修', '2026-11-30 08:40:00+08'::timestamptz),
    (6,  'aaaaaaaa-5000-0000-0000-000000000006', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '图文线索匹配门锁维修，置信度 0.94', '2026-11-30 08:45:00+08'),
    (7,  'aaaaaaaa-5000-0000-0000-000000000007', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '业主电话报修厨房返味', '2026-11-29 19:10:00+08'),
    (8,  'aaaaaaaa-5000-0000-0000-000000000007', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '紧急程度判定为 EMERGENCY', '2026-11-29 19:12:00+08'),
    (9,  'aaaaaaaa-5000-0000-0000-000000000008', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '业主端提交电路报修', '2026-11-29 10:20:00+08'),
    (10, 'aaaaaaaa-5000-0000-0000-000000000008', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '电路专长匹配，置信度 0.89', '2026-11-29 10:25:00+08'),
    (11, 'aaaaaaaa-5000-0000-0000-000000000009', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '空调外机异响报修', '2026-11-28 14:00:00+08'),
    (12, 'aaaaaaaa-5000-0000-0000-000000000009', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '综合维修能力匹配', '2026-11-28 14:05:00+08'),
    (13, 'aaaaaaaa-5000-0000-0000-000000000009', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给王强', '2026-11-28 14:10:00+08'),
    (14, 'aaaaaaaa-5000-0000-0000-000000000010', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '楼道感应灯报修', '2026-11-27 09:30:00+08'),
    (15, 'aaaaaaaa-5000-0000-0000-000000000010', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '公共设施专长匹配', '2026-11-27 09:40:00+08'),
    (16, 'aaaaaaaa-5000-0000-0000-000000000010', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给李伟', '2026-11-27 09:45:00+08'),
    (17, 'aaaaaaaa-5000-0000-0000-000000000011', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '门禁读卡器故障', '2026-11-26 16:20:00+08'),
    (18, 'aaaaaaaa-5000-0000-0000-000000000011', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '门锁门禁专长匹配', '2026-11-26 16:25:00+08'),
    (19, 'aaaaaaaa-5000-0000-0000-000000000011', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给演示维修', '2026-11-26 16:30:00+08'),
    (20, 'aaaaaaaa-5000-0000-0000-000000000011', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000015'::uuid, '演示维修', '维修人员接单', '2026-11-26 17:00:00+08'),
    (21, 'aaaaaaaa-5000-0000-0000-000000000012', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '卫生间角阀渗水', '2026-11-25 11:10:00+08'),
    (22, 'aaaaaaaa-5000-0000-0000-000000000012', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '水管维修专长匹配', '2026-11-25 11:15:00+08'),
    (23, 'aaaaaaaa-5000-0000-0000-000000000012', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '经理人工指派王强', '2026-11-25 11:20:00+08'),
    (24, 'aaaaaaaa-5000-0000-0000-000000000012', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000017'::uuid, '王强', '维修人员接单', '2026-11-25 11:40:00+08'),
    (25, 'aaaaaaaa-5000-0000-0000-000000000013', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '配电箱焦糊味，紧急报修', '2026-11-24 08:15:00+08'),
    (26, 'aaaaaaaa-5000-0000-0000-000000000013', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '紧急电路工单，优先派单', '2026-11-24 08:20:00+08'),
    (27, 'aaaaaaaa-5000-0000-0000-000000000013', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给李伟', '2026-11-24 08:20:00+08'),
    (28, 'aaaaaaaa-5000-0000-0000-000000000013', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000018'::uuid, '李伟', '维修人员接单', '2026-11-24 08:35:00+08'),
    (29, 'aaaaaaaa-5000-0000-0000-000000000014', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '卧室墙面渗水', '2026-11-22 13:40:00+08'),
    (30, 'aaaaaaaa-5000-0000-0000-000000000014', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '综合维修能力匹配', '2026-11-22 13:45:00+08'),
    (31, 'aaaaaaaa-5000-0000-0000-000000000014', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '人工指派王强', '2026-11-22 13:50:00+08'),
    (32, 'aaaaaaaa-5000-0000-0000-000000000014', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000017'::uuid, '王强', '维修人员接单', '2026-11-22 14:00:00+08'),
    (33, 'aaaaaaaa-5000-0000-0000-000000000015', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '空调清洗保养', '2026-11-20 09:00:00+08'),
    (34, 'aaaaaaaa-5000-0000-0000-000000000015', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '综合维修能力匹配', '2026-11-20 09:05:00+08'),
    (35, 'aaaaaaaa-5000-0000-0000-000000000015', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给李伟', '2026-11-20 09:10:00+08'),
    (36, 'aaaaaaaa-5000-0000-0000-000000000015', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000018'::uuid, '李伟', '维修人员接单', '2026-11-20 09:20:00+08'),
    (37, 'aaaaaaaa-5000-0000-0000-000000000015', 'COMPLETED',  'IN_PROGRESS',        'PENDING_INSPECTION',  'STAFF', 'aaaaaaaa-0000-0000-0000-000000000018'::uuid, '李伟', '清洗完成，等待经理验收', '2026-11-21 16:00:00+08'),
    (38, 'aaaaaaaa-5000-0000-0000-000000000016', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '阳台地漏排水缓慢', '2026-11-19 15:30:00+08'),
    (39, 'aaaaaaaa-5000-0000-0000-000000000016', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '水管维修专长匹配', '2026-11-19 15:35:00+08'),
    (40, 'aaaaaaaa-5000-0000-0000-000000000016', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给王强', '2026-11-19 15:35:00+08'),
    (41, 'aaaaaaaa-5000-0000-0000-000000000016', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000017'::uuid, '王强', '维修人员接单', '2026-11-19 15:45:00+08'),
    (42, 'aaaaaaaa-5000-0000-0000-000000000016', 'COMPLETED',  'IN_PROGRESS',        'PENDING_INSPECTION',  'STAFF', 'aaaaaaaa-0000-0000-0000-000000000017'::uuid, '王强', '疏通完成，等待验收', '2026-11-20 10:30:00+08'),
    (43, 'aaaaaaaa-5000-0000-0000-000000000017', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '更换入户门锁芯', '2026-11-15 10:00:00+08'),
    (44, 'aaaaaaaa-5000-0000-0000-000000000017', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '门锁门禁专长匹配', '2026-11-15 10:05:00+08'),
    (45, 'aaaaaaaa-5000-0000-0000-000000000017', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给演示维修', '2026-11-15 10:15:00+08'),
    (46, 'aaaaaaaa-5000-0000-0000-000000000017', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000015'::uuid, '演示维修', '维修人员接单', '2026-11-15 10:30:00+08'),
    (47, 'aaaaaaaa-5000-0000-0000-000000000017', 'COMPLETED',  'IN_PROGRESS',        'PENDING_INSPECTION',  'STAFF', 'aaaaaaaa-0000-0000-0000-000000000015'::uuid, '演示维修', '锁芯更换完成', '2026-11-16 14:00:00+08'),
    (48, 'aaaaaaaa-5000-0000-0000-000000000017', 'INSPECTION_PASSED', 'PENDING_INSPECTION', 'CLOSED',      'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '业主确认维修效果，验收通过', '2026-11-16 15:00:00+08'),
    (49, 'aaaaaaaa-5000-0000-0000-000000000018', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '客厅开关面板接触不良', '2026-11-12 09:20:00+08'),
    (50, 'aaaaaaaa-5000-0000-0000-000000000018', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '电路专长匹配', '2026-11-12 09:35:00+08'),
    (51, 'aaaaaaaa-5000-0000-0000-000000000018', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给李伟', '2026-11-12 09:36:00+08'),
    (52, 'aaaaaaaa-5000-0000-0000-000000000018', 'ACCEPTED',   'PENDING_ACCEPTANCE', 'IN_PROGRESS',         'STAFF', 'aaaaaaaa-0000-0000-0000-000000000018'::uuid, '李伟', '维修人员接单', '2026-11-12 09:40:00+08'),
    (53, 'aaaaaaaa-5000-0000-0000-000000000018', 'COMPLETED',  'IN_PROGRESS',        'PENDING_INSPECTION',  'STAFF', 'aaaaaaaa-0000-0000-0000-000000000018'::uuid, '李伟', '面板更换完成', '2026-11-13 11:00:00+08'),
    (54, 'aaaaaaaa-5000-0000-0000-000000000018', 'INSPECTION_PASSED', 'PENDING_INSPECTION', 'CLOSED',      'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '验收通过，系统自动关单', '2026-11-13 12:00:00+08'),
    (55, 'aaaaaaaa-5000-0000-0000-000000000019', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '空调外机移机申请', '2026-11-29 11:00:00+08'),
    (56, 'aaaaaaaa-5000-0000-0000-000000000019', 'CLASSIFIED', 'PENDING_INFO',       'PENDING_ASSIGNMENT',  'AGENT', NULL, '维修Agent',   '综合维修能力匹配', '2026-11-29 11:05:00+08'),
    (57, 'aaaaaaaa-5000-0000-0000-000000000019', 'ASSIGNED',   'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',  'AGENT', NULL, '维修Agent',   '自动派单给王强', '2026-11-29 11:10:00+08'),
    (58, 'aaaaaaaa-5000-0000-0000-000000000019', 'ASSIGNMENT_REJECTED', 'PENDING_ACCEPTANCE', 'REJECTED',   'STAFF', 'aaaaaaaa-0000-0000-0000-000000000017'::uuid, '王强', '无高空作业资质，退回改派', '2026-11-29 11:30:00+08'),
    (59, 'aaaaaaaa-5000-0000-0000-000000000020', 'CREATED',    NULL,                 'PENDING_INFO',        'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '业主报修噪音问题', '2026-11-30 07:50:00+08'),
    (60, 'aaaaaaaa-5000-0000-0000-000000000020', 'CANCELLED',  'PENDING_INFO',       'CANCELLED',           'STAFF', 'aaaaaaaa-0000-0000-0000-000000000001'::uuid, '种子管理员', '核实为邻居装修，业主取消', '2026-11-30 08:10:00+08')
)
INSERT INTO work_order_event (id, tenant_id, community_id, work_order_id, action, from_state, to_state,
    actor_type, actor_id, actor_name, comment, occurred_at)
SELECT ('aaaaaaaa-5101-0000-0000-' || lpad(seq::text, 12, '0'))::uuid,
       '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
       wo::uuid, action, from_state, to_state, actor_type, actor_id, actor_name, comment, occurred_at
FROM e
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------
-- 5. 追加客服会话与消息（12 个会话）
-- ---------------------------------------------------------------------
DO $$
DECLARE
    c INT;
    conv UUID;
    owner UUID;
    unit UUID;
    st TEXT;
    ctrl TEXT;
    proc TEXT;
    unread BOOLEAN;
    owner_name TEXT;
    t0 TIMESTAMPTZ;
    msg TEXT;
    reply TEXT;
BEGIN
    FOR c IN 1..12 LOOP
        conv := ('aaaaaaaa-6000-0000-0000-' || lpad((c + 3)::text, 12, '0'))::uuid;
        owner := ('cccccccc-0000-0000-0000-' || lpad((c + 2)::text, 12, '0'))::uuid;
        unit := ('eeeeeeee-0000-0000-0000-' || lpad((c + 2)::text, 12, '0'))::uuid;
        SELECT name INTO owner_name FROM owner_contact WHERE id = ('bbbbbbbb-0000-0000-0000-' || lpad((c + 2)::text, 12, '0'))::uuid;

        IF c % 5 = 0 THEN st := 'RESOLVED'; ctrl := 'AGENT_ACTIVE'; proc := 'RESULT'; unread := false;
        ELSIF c % 5 = 1 THEN st := 'OPEN'; ctrl := 'AGENT_ACTIVE'; proc := 'RESULT'; unread := false;
        ELSIF c % 5 = 2 THEN st := 'WAITING_OWNER'; ctrl := 'AGENT_ACTIVE'; proc := 'RESULT'; unread := true;
        ELSIF c % 5 = 3 THEN st := 'WAITING_STAFF'; ctrl := 'HUMAN_TAKEOVER'; proc := 'WAITING_HUMAN'; unread := false;
        ELSE st := 'OPEN'; ctrl := 'PAUSED'; proc := 'DEGRADED'; unread := false;
        END IF;

        INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, unit_id, status, control_state,
                                  processing_state, has_unread_for_owner, version, source, created_at, updated_at)
        VALUES (conv, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', owner, unit,
                st, ctrl, proc, unread, 0, 'OWNER',
                (TIMESTAMPTZ '2026-11-19 09:00:00+08' + ((c - 1) || ' days')::interval),
                (TIMESTAMPTZ '2026-11-19 09:20:00+08' + ((c - 1) || ' days')::interval))
        ON CONFLICT DO NOTHING;

        IF ctrl IN ('HUMAN_TAKEOVER', 'PAUSED') THEN
            INSERT INTO conversation_control_event (id, tenant_id, community_id, conversation_id, state_from, state_to,
                                                    operator_id, reason, occurred_at)
            VALUES (('aaaaaaaa-6200-0000-0000-' || lpad(c::text, 12, '0'))::uuid,
                    '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', conv,
                    'AGENT_ACTIVE', ctrl, 'aaaaaaaa-0000-0000-0000-000000000011',
                    CASE WHEN ctrl = 'PAUSED' THEN '业主提出账单争议，暂停 Agent 自动回复' ELSE '业主诉求复杂，转人工处理' END,
                    (TIMESTAMPTZ '2026-11-19 09:10:00+08' + ((c - 1) || ' days')::interval))
            ON CONFLICT DO NOTHING;
        END IF;

        msg := CASE c % 6
            WHEN 1 THEN '物业费发票怎么开？'
            WHEN 2 THEN '楼道灯坏了什么时候能修？'
            WHEN 3 THEN '地下车库月租怎么办理？'
            WHEN 4 THEN '家里卫生间漏水，需要紧急处理'
            WHEN 5 THEN '装修需要办理哪些手续？'
            ELSE '快递柜在小区什么位置？'
        END;
        reply := CASE c % 6
            WHEN 1 THEN '您好，物业费发票可在缴费后联系财务开具，支持电子发票，请提供开票信息。'
            WHEN 2 THEN '您好，已记录楼道灯故障，维修师傅会在今天上门检查，请留意通知。'
            WHEN 3 THEN '您好，地下车库月租请携带行驶证到物业办公室办理，月租 300 元。'
            WHEN 4 THEN '您好，已为您登记紧急报修，维修人员会尽快联系您，请保持电话畅通。'
            WHEN 5 THEN '您好，装修需提前到物业办理登记，提交施工方案并缴纳装修保证金。'
            ELSE '您好，快递柜位于小区东门物业服务中心旁，24 小时可用。'
        END;

        t0 := TIMESTAMPTZ '2026-11-19 09:00:00+08' + ((c - 1) || ' days')::interval;

        INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name,
                             channel, content, created_at)
        VALUES (('aaaaaaaa-6101-0000-0000-' || lpad((c * 10 + 1)::text, 12, '0'))::uuid,
                '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', conv,
                'OWNER', owner, owner_name, 'OWNER_WEB', msg, t0)
        ON CONFLICT DO NOTHING;
        INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name,
                             channel, content, created_at)
        VALUES (('aaaaaaaa-6101-0000-0000-' || lpad((c * 10 + 2)::text, 12, '0'))::uuid,
                '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', conv,
                'AGENT', NULL, '客服Agent', 'OWNER_WEB', reply, t0 + interval '5 minutes')
        ON CONFLICT DO NOTHING;
        INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name,
                             channel, content, created_at)
        VALUES (('aaaaaaaa-6101-0000-0000-' || lpad((c * 10 + 3)::text, 12, '0'))::uuid,
                '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', conv,
                CASE WHEN ctrl = 'HUMAN_TAKEOVER' THEN 'STAFF' ELSE 'OWNER' END,
                CASE WHEN ctrl = 'HUMAN_TAKEOVER' THEN 'aaaaaaaa-0000-0000-0000-000000000011'::uuid ELSE owner END,
                CASE WHEN ctrl = 'HUMAN_TAKEOVER' THEN '演示客服' ELSE owner_name END,
                'OWNER_WEB',
                CASE WHEN ctrl = 'HUMAN_TAKEOVER' THEN '您好，我是物业客服，已接手处理您的问题，稍后电话与您确认。' ELSE '好的，谢谢！' END,
                t0 + interval '20 minutes')
        ON CONFLICT DO NOTHING;
    END LOOP;
END $$;

-- ---------------------------------------------------------------------
-- 6. 催缴策略、任务、提醒、承诺与争议
-- ---------------------------------------------------------------------
INSERT INTO collection_strategy (id, tenant_id, community_id, nodes, version, created_by, updated_by)
VALUES ('aaaaaaaa-9000-0000-0000-000000000001', '11111111-1111-1111-1111-111111111111',
        '22222222-2222-2222-2222-222222222222',
        '{"1":{"enabled":true,"channel":"OWNER_WEB"},"7":{"enabled":true,"channel":"OWNER_WEB"},"15":{"enabled":true,"channel":"OWNER_WEB"},"30":{"enabled":true,"channel":"OWNER_WEB"}}'::jsonb,
        1, 'aaaaaaaa-0000-0000-0000-000000000001', 'aaaaaaaa-0000-0000-0000-000000000001')
ON CONFLICT DO NOTHING;

DO $$
DECLARE
    r RECORD;
    suffix TEXT;
    u INT;
    m INT;
    stage INT;
    task_status TEXT;
    task_uuid UUID;
    st INT;
    reminder_uuid UUID;
    promise_uuid UUID;
    dispute_uuid UUID;
BEGIN
    FOR r IN
        SELECT b.id AS bill_id, b.unit_id, b.period_start, b.due_date, b.unpaid_amount,
               bo.owner_account_id
          FROM bill b
          JOIN property_owner_binding bo ON bo.unit_id = b.unit_id AND bo.is_primary_payer = true
         WHERE b.period_start IN (DATE '2026-09-01', DATE '2026-10-01')
           AND b.status IN ('CONFIRMED_UNPAID', 'PARTIALLY_PAID')
           AND b.id::text LIKE 'aaaaaaaa-3001-%'
         ORDER BY b.period_start, b.unit_id
    LOOP
        suffix := right(replace(r.bill_id::text, '-', ''), 12);
        u := (right(replace(r.bill_id::text, '-', ''), 12)::bigint / 100)::int;
        m := (right(replace(r.bill_id::text, '-', ''), 12)::bigint % 100)::int;
        stage := CASE WHEN m = 9 THEN 30 ELSE 15 END;
        task_status := CASE WHEN u % 7 = 0 THEN 'PAUSED' ELSE 'ACTIVE' END;
        task_uuid := ('aaaaaaaa-7001-0000-0000-' || suffix)::uuid;

        INSERT INTO collection_task (id, tenant_id, community_id, bill_id, unit_id, owner_account_id,
                                     status, current_stage, paused_reason, paused_at, next_action_at, version, source)
        VALUES (task_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                r.bill_id, r.unit_id, r.owner_account_id, task_status, stage,
                CASE WHEN task_status = 'PAUSED' THEN '业主提出服务争议，暂停催缴' ELSE NULL END,
                CASE WHEN task_status = 'PAUSED' THEN TIMESTAMPTZ '2026-11-25 10:00:00+08' ELSE NULL END,
                CASE WHEN task_status = 'ACTIVE' THEN TIMESTAMPTZ '2026-12-06 09:00:00+08' ELSE NULL END,
                1, CASE WHEN u % 5 = 0 THEN 'MANUAL' ELSE 'SCAN' END)
        ON CONFLICT DO NOTHING;

        FOREACH st IN ARRAY ARRAY[1, 7, 15, 30] LOOP
            IF st <= stage THEN
                reminder_uuid := ('aaaaaaaa-7101-0000-0000-' || right(suffix, 8) || lpad(st::text, 4, '0'))::uuid;
                INSERT INTO collection_reminder (id, tenant_id, community_id, collection_task_id, stage,
                                                 template_id, content, channel, business_key, status, sent_at)
                VALUES (reminder_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                        task_uuid, st, 'REMINDER_' || st,
                        CASE st
                            WHEN 1 THEN '尊敬的业主，您有一笔物业费待缴纳，请及时处理。'
                            WHEN 7 THEN '尊敬的业主，您的物业费已逾期 7 天，请尽快缴纳。'
                            WHEN 15 THEN '尊敬的业主，您的物业费已逾期 15 天，请尽快缴纳，以免影响您的信用。'
                            ELSE '尊敬的业主，您的物业费已逾期 30 天，催缴函已生成，请尽快处理。'
                        END,
                        'OWNER_WEB', format('REM-2026-%s-%s', suffix, st), 'SENT',
                        ((r.due_date + st)::timestamp + time '09:00') AT TIME ZONE 'Asia/Shanghai')
                ON CONFLICT DO NOTHING;
            END IF;
        END LOOP;

        IF task_status = 'ACTIVE' AND stage = 15 AND u % 4 = 0 THEN
            promise_uuid := ('aaaaaaaa-7201-0000-0000-' || suffix)::uuid;
            INSERT INTO payment_promise (id, tenant_id, community_id, collection_task_id, bill_id, unit_id,
                                         owner_account_id, promised_date, amount, status, version)
            VALUES (promise_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                    task_uuid, r.bill_id, r.unit_id, r.owner_account_id, DATE '2026-12-05', r.unpaid_amount,
                    'RECORDED', 1)
            ON CONFLICT DO NOTHING;
        ELSIF task_status = 'ACTIVE' AND stage = 30 AND u % 8 = 0 THEN
            promise_uuid := ('aaaaaaaa-7201-0000-0000-' || suffix)::uuid;
            INSERT INTO payment_promise (id, tenant_id, community_id, collection_task_id, bill_id, unit_id,
                                         owner_account_id, promised_date, amount, status, broken_at, version)
            VALUES (promise_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                    task_uuid, r.bill_id, r.unit_id, r.owner_account_id, DATE '2026-11-20', r.unpaid_amount,
                    'BROKEN', TIMESTAMPTZ '2026-11-21 09:00:00+08', 1)
            ON CONFLICT DO NOTHING;
        ELSIF task_status = 'ACTIVE' AND stage = 30 AND u % 9 = 0 THEN
            promise_uuid := ('aaaaaaaa-7201-0000-0000-' || suffix)::uuid;
            INSERT INTO payment_promise (id, tenant_id, community_id, collection_task_id, bill_id, unit_id,
                                         owner_account_id, promised_date, amount, status, version)
            VALUES (promise_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                    task_uuid, r.bill_id, r.unit_id, r.owner_account_id, DATE '2026-11-30', r.unpaid_amount,
                    'DUE', 1)
            ON CONFLICT DO NOTHING;
        END IF;

        IF task_status = 'PAUSED' THEN
            dispute_uuid := ('aaaaaaaa-7301-0000-0000-' || suffix)::uuid;
            INSERT INTO service_dispute (id, tenant_id, community_id, unit_id, owner_account_id, reason,
                                         status, paused_at, paused_by, version)
            VALUES (dispute_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                    r.unit_id, r.owner_account_id, '业主对物业费账期金额提出异议，要求核对后再缴', 'OPEN',
                    TIMESTAMPTZ '2026-11-25 10:00:00+08', 'STAFF', 1)
            ON CONFLICT DO NOTHING;
        END IF;
    END LOOP;
END $$;

-- ---------------------------------------------------------------------
-- 7. 追加知识库文章（多受众，含不可变修订版与章节）
-- ---------------------------------------------------------------------
DO $$
DECLARE
    r RECORD;
    article_uuid UUID;
    version_uuid UUID;
    section_uuid UUID;
    aud TEXT;
BEGIN
    FOR r IN
        SELECT * FROM (VALUES
            (6, 'page-elevator-safety', 'SOP', '电梯使用安全须知', '安全',
             '电梯使用安全须知：请勿在电梯内追逐打闹；请勿超载；携带宠物请抱好或使用宠物袋；遇困梯请按紧急呼叫按钮并等待救援，切勿强行扒门。',
             ARRAY['OWNER']),
            (7, 'page-renovation-rules', 'POLICY', '装修管理规定', '规则',
             '装修管理规定：装修前须到物业办理登记，提交施工方案与施工单位资质；施工时间为工作日 8:30-12:00、14:00-18:00；周末及节假日禁止产生噪音的施工；装修垃圾须袋装并放置到指定堆放点。',
             ARRAY['OWNER','STAFF']),
            (8, 'page-fire-lane', 'POLICY', '消防通道管理办法', '安全',
             '消防通道管理办法：楼道、消防通道严禁堆放杂物和停放电动车；消防设施周围禁止遮挡；发现占用消防通道请及时联系物业；违规占用将按消防法规处理。',
             ARRAY['OWNER','STAFF']),
            (9, 'page-water-troubleshooting', 'TROUBLESHOOTING', '水电维修常见问题排查', '报修',
             '水电维修常见问题排查：跳闸时先关闭大功率电器再复位；水龙头滴水多为阀芯磨损；下水返味常见于存水弯干涸；角阀渗水应先关闭总阀。无法处理时请报修并说明故障位置。',
             ARRAY['REPAIR']),
            (10, 'page-lock-repair-sop', 'SOP', '门禁锁具维修作业指引', '报修',
             '门禁锁具维修作业指引：到场先核对工单与房屋信息；检查读卡器供电与线路；更换锁芯须业主确认型号；作业完成后测试反锁、刷卡与门禁联动；清场并请业主签字确认。',
             ARRAY['REPAIR','STAFF']),
            (11, 'page-collection-script', 'FAQ', '催缴沟通话术与合规要求', '缴费',
             '催缴沟通话术与合规要求：先核对业主身份与账单；说明欠费账期、金额与缴费方式；不得使用威胁、骚扰或公开欠费信息；业主提出争议时暂停催缴并登记服务争议；承诺还款须记录日期与金额。',
             ARRAY['COLLECTION','STAFF']),
            (12, 'page-pet-rules', 'POLICY', '宠物管理规定', '规则',
             '宠物管理规定：小区内遛犬须束牵引绳并由成年人牵领；大型犬只须佩戴嘴套；请及时清理宠物粪便；电梯内请抱好宠物或使用宠物袋；夜间请避免宠物吠叫影响邻居。',
             ARRAY['OWNER']),
            (13, 'page-waste-sorting', 'FAQ', '垃圾分类指引', '服务',
             '垃圾分类指引：可回收物投放蓝色桶，厨余垃圾投放绿色桶，有害垃圾投放红色桶，其他垃圾投放灰色桶；投放时间每日 7:00-9:00、18:00-20:00；大件垃圾请预约物业上门清运。',
             ARRAY['OWNER'])
        ) AS t(n, slug, page_type, title, category, content, audiences)
    LOOP
        article_uuid := ('aaaaaaaa-8000-0000-0000-' || lpad(r.n::text, 12, '0'))::uuid;
        version_uuid := ('aaaaaaaa-8100-0000-0000-' || lpad(r.n::text, 12, '0'))::uuid;
        section_uuid := ('aaaaaaaa-8200-0000-0000-' || lpad(r.n::text, 12, '0'))::uuid;

        INSERT INTO knowledge_article (id, tenant_id, community_id, slug, page_type, title, content, category,
                                       status, published_at, published_by, version)
        VALUES (article_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                r.slug, r.page_type, r.title, r.content, r.category, 'DRAFT',
                TIMESTAMPTZ '2026-11-25 10:00:00+08', 'aaaaaaaa-0000-0000-0000-000000000001', 0)
        ON CONFLICT DO NOTHING;

        INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id, version_no, title, summary,
                                               aliases, category, content_md, headings_json, content_hash, status,
                                               source_kind, created_at, updated_at, published_by, published_at)
        VALUES (version_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                article_uuid, 1, r.title, left(r.content, 120), '{}', r.category, r.content, '[]'::jsonb,
                md5(r.content), 'PUBLISHED', 'MANUAL',
                TIMESTAMPTZ '2026-11-25 10:00:00+08', TIMESTAMPTZ '2026-11-25 10:00:00+08',
                'aaaaaaaa-0000-0000-0000-000000000001', TIMESTAMPTZ '2026-11-25 10:00:00+08')
        ON CONFLICT DO NOTHING;

        INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal, heading, heading_path,
                                       anchor, content, char_count, content_hash)
        VALUES (section_uuid, '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222',
                version_uuid, 1, '正文', ARRAY[r.title], 'body', r.content, char_length(r.content), md5(r.content))
        ON CONFLICT DO NOTHING;

        FOREACH aud IN ARRAY r.audiences LOOP
            INSERT INTO knowledge_article_audience (tenant_id, community_id, article_id, audience, allowed_roles)
            VALUES ('11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', article_uuid, aud,
                    CASE WHEN aud = 'STAFF' THEN ARRAY['ROLE-001','ROLE-002'] ELSE NULL END)
            ON CONFLICT DO NOTHING;
        END LOOP;

        UPDATE knowledge_article
           SET status = 'PUBLISHED', published_version_id = version_uuid,
               published_at = TIMESTAMPTZ '2026-11-25 10:00:00+08'
         WHERE id = article_uuid AND published_version_id IS NULL;
    END LOOP;
END $$;

-- ---------------------------------------------------------------------
-- 8. 待审批事项（两条自动派单待经理确认，可直接在审批队列演示通过）
-- ---------------------------------------------------------------------
INSERT INTO approval_request (id, tenant_id, community_id, action_type, target_type, target_id, target_summary,
    target_version, status, risk_level, requires_role003, requester_id, requester_name, requester_type, reason,
    expected_side_effects, payload, expires_at, version, created_at, updated_at)
VALUES
    ('aaaaaaaa-7400-0000-0000-000000000001', '11111111-1111-1111-1111-111111111111',
     '22222222-2222-2222-2222-222222222222', 'WORK_ORDER_ASSIGNMENT', 'workOrder',
     'aaaaaaaa-5000-0000-0000-000000000006', '门锁维修 · 3号楼301', 0, 'PENDING', 'L2', false,
     'aaaaaaaa-0000-0000-0000-000000000001', '客服Agent', 'AGENT',
     '维修 Agent 推荐演示维修处理门锁故障，等待经理确认派单',
     '生成一条派单记录并通知维修人员',
     '{"repairerId":"aaaaaaaa-0000-0000-0000-000000000015","expectedCompletionAt":"2026-12-01T18:00:00+08:00","recommendationReason":"具备门锁门禁专长且在岗"}'::jsonb,
     now() + interval '24 hours', 0, now(), now()),
    ('aaaaaaaa-7400-0000-0000-000000000002', '11111111-1111-1111-1111-111111111111',
     '22222222-2222-2222-2222-222222222222', 'WORK_ORDER_ASSIGNMENT', 'workOrder',
     'aaaaaaaa-5000-0000-0000-000000000007', '水管维修 · 3号楼302', 0, 'PENDING', 'L2', false,
     'aaaaaaaa-0000-0000-0000-000000000001', '客服Agent', 'AGENT',
     '紧急返味工单推荐王强处理，等待经理确认派单',
     '生成一条派单记录并通知维修人员',
     '{"repairerId":"aaaaaaaa-0000-0000-0000-000000000017","expectedCompletionAt":"2026-12-01T18:00:00+08:00","recommendationReason":"水管维修专长且在岗"}'::jsonb,
     now() + interval '24 hours', 0, now(), now())
ON CONFLICT DO NOTHING;

SELECT '演示增量数据插入完成' AS status;
