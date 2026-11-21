package com.propertyagent.server.billing;

import io.minio.MinioClient;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.billing.api.StaffBillDrilldownQuery;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Arrears list and collection-rate stats integration tests.
 *
 * Covers:
 * - listArrears with all filters (feeType, unitId, ownerAccountId, period, minArrearsDays)
 * - ownerAccountId filter resolves to primary payer bindings
 * - collectionRate stats with mixed bill states (PAID, PARTIALLY_PAID, CANCELLED, not-yet-due)
 * - CANCELLED bills excluded from confirmedAmount denominator
 * - arrearsDays calculation from due_date to current date
 * - cashReceivedAmount uses payment paid_at, not bill period
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class BillingArrearsStatsIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID UNIT = UUID.fromString("b6000000-0000-0000-0000-000000000001");
    private static final UUID PRIMARY_OWNER = UUID.fromString("b6000000-0000-0000-0000-000000000002");
    private static final UUID SECONDARY_OWNER = UUID.fromString("b6000000-0000-0000-0000-000000000003");
    private static final String INTERNAL_PASSWORD = "Finance@2026";
    private static final String OWNER_PASSWORD = "Owner@2026";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY.toString());
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired StaffUnpaidQuery staffUnpaid;
    @Autowired StaffBillDrilldownQuery drill;
    @Autowired com.propertyagent.server.billing.api.StaffLoopBillingQuery loopBilling;
    @Autowired com.propertyagent.server.collection.api.StaffCollectionTaskQuery loopTasks;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE payment_adjustment,payment_allocation,payment,bill_preview,bill,charge_standard,"
                + "agent_run,conversation_control_event,intent,message,conversation,idempotency_record,"
                + "property_owner_binding,owner_contact_unit,property_unit,building,owner_account,owner_contact,"
                + "role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        insertInternal("finance", "ROLE-003");
        insertInternal("manager", "ROLE-001");
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "1栋", "B1");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, building, "1-101", 100.00);
        insertOwner(PRIMARY_OWNER, UUID.randomUUID(), "13800001001", "主要业主");
        insertOwner(SECONDARY_OWNER, UUID.randomUUID(), "13800001002", "共同业主");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, PRIMARY_OWNER, true);
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, SECONDARY_OWNER, false);
    }

    // ── 1. listArrears with all filters ──────────────────────────────────────

    @Test
    void staffLoopResolvesBusinessNumbersAndReadsOnlyMatchingTasksAndRegisteredReceipts() {
        var first = insertConfirmedBill("LOOP-1", 70, "2026-03-01", "2026-03-31", "PROPERTY_FEE", "2026-04-05");
        var other = insertConfirmedBill("LOOP-2", 30, "2026-04-01", "2026-04-30", "PROPERTY_FEE", "2026-04-15");
        seed.update("INSERT INTO collection_task(tenant_id,community_id,bill_id,unit_id,owner_account_id,status) VALUES(?,?,?,?,?,'ACTIVE')",
                TENANT, COMMUNITY, first, UNIT, PRIMARY_OWNER);
        trendPayment("20.00","2026-03-31T15:59:59Z","CASH");
        trendPayment("39.00","2026-03-31T16:00:00Z","CASH");
        var tx=new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setReadOnly(true);
        TenantContext.set(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        try {
            tx.executeWithoutResult(s -> {
                var march=java.time.YearMonth.of(2026,3);
                var unpaid=loopBilling.unpaid(march, LocalDate.of(2026,4,20),15);
                assertEquals(1,unpaid.totals().bills());
                assertEquals("LOOP-1",unpaid.items().get(0).billNo());
                assertEquals("70.00",unpaid.items().get(0).unpaidAmount());
                assertEquals(java.util.List.of(first),loopBilling.idsForNumbers(java.util.List.of("LOOP-1")));
                assertEquals("LOOP-2",loopBilling.numbers(java.util.List.of(other)).get(other));
                assertEquals("20.00",loopBilling.receipts(march).netAmount());
                assertEquals(1,loopTasks.list(java.util.List.of(first),"ACTIVE").total());
                assertEquals(0,loopTasks.list(java.util.List.of(other),null).total());
                assertEquals(0,loopTasks.list(java.util.List.of(),null).total());
            });
        } finally {TenantContext.clear();}
    }

    @Test
    void drilldownKeepsTheSourceFilterAndVerifiesTheSelectedBindingAndBillVersion() {
        UUID secondUnit = addPrimaryUnit("2-202", PRIMARY_OWNER);
        UUID otherUnit = addPrimaryUnit("3-303", SECONDARY_OWNER);
        seed.update("UPDATE owner_contact SET name='同名' WHERE tenant_id=?", TENANT);
        insertConfirmedBill("M01", 120, "2026-03-01", "2026-03-31", "PROPERTY_FEE", "2026-03-31");
        seed.update("UPDATE bill SET paid_amount=20, unpaid_amount=100, status='PARTIALLY_PAID' WHERE no='M01'");
        UUID target = insertConfirmedBillToUnit("M02",secondUnit,60,"2026-03-01","2026-03-31","PROPERTY_FEE","2026-04-15");
        insertConfirmedBillToUnit("M03",otherUnit,80,"2026-03-01","2026-03-31","PROPERTY_FEE","2026-04-05");
        insertConfirmedBillToUnit("A01",secondUnit,46,"2026-04-01","2026-04-30","PROPERTY_FEE","2026-04-03");
        insertConfirmedBillToUnit("K01",secondUnit,37,"2026-03-01","2026-03-31","PARKING_FEE","2026-04-01");
        var month = java.time.YearMonth.of(2026,3);
        var date = LocalDate.of(2026,4,20);
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setReadOnly(true);
        TenantContext.set(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        try {
            var selected = tx.execute(s -> {
                var first = drill.payers(month,date,null,0,1);
                var second = drill.payers(month,date,null,1,1);
                assertEquals(2, first.total());
                assertEquals("同名", first.items().get(0).name());
                assertEquals("同名", second.items().get(0).name());
                assertEquals(PRIMARY_OWNER, first.items().get(0).id());
                assertEquals(SECONDARY_OWNER, second.items().get(0).id());
                assertEquals("1-101", first.items().get(0).unitHint());
                assertEquals("160.00", first.items().get(0).amount());
                var page = drill.choices(month,date,null,PRIMARY_OWNER,1,1);
                assertEquals(2, page.total());
                var chosen = page.items().get(0);
                assertEquals(target, chosen.id());
                assertEquals("M02", chosen.no());
                assertEquals("60.00", chosen.amount());
                assertEquals("0.00", chosen.paidAmount());
                assertEquals("60.00", chosen.unpaidAmount());
                var overdue = drill.choices(month,date,15,PRIMARY_OWNER,0,10);
                assertEquals(1, overdue.total());
                assertEquals("M01", overdue.items().get(0).no());
                assertEquals("100.00", overdue.items().get(0).unpaidAmount());
                assertEquals(0, drill.choices(month,date,null,PRIMARY_OWNER,20,1).items().size());
                org.junit.jupiter.api.Assertions.assertTrue(drill.matches(month,date,null,PRIMARY_OWNER,target,0,chosen.bindingId()));
                org.junit.jupiter.api.Assertions.assertFalse(drill.matches(month,date,15,PRIMARY_OWNER,target,0,chosen.bindingId()));
                org.junit.jupiter.api.Assertions.assertFalse(drill.matches(month,date,null,SECONDARY_OWNER,target,0,chosen.bindingId()));
                return chosen;
            });
            assertNotNull(selected);
            seed.update("UPDATE property_owner_binding SET effective_to=CURRENT_DATE WHERE id=?", selected.bindingId());
            seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from) VALUES(?,?,?,?,?,true,CURRENT_DATE)",
                    UUID.randomUUID(), TENANT, COMMUNITY, secondUnit, PRIMARY_OWNER);
            org.junit.jupiter.api.Assertions.assertEquals(Boolean.FALSE, tx.execute(s ->
                    drill.matches(month,date,null,PRIMARY_OWNER,target,0,selected.bindingId())));
            var fresh = tx.execute(s -> drill.choices(month,date,null,PRIMARY_OWNER,1,1).items().get(0));
            seed.update("UPDATE bill SET version=version+1 WHERE id=?", target);
            org.junit.jupiter.api.Assertions.assertEquals(Boolean.FALSE, tx.execute(s ->
                    drill.matches(month,date,null,PRIMARY_OWNER,target,fresh.version(),fresh.bindingId())));
        } finally {
            TenantContext.clear();
        }
    }

    private UUID addPrimaryUnit(String name, UUID owner) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area) SELECT ?, tenant_id,community_id,building_id,?,80 FROM property_unit WHERE id=?",
                id, name, UNIT);
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from) VALUES(?,?,?,?,?,true,CURRENT_DATE)",
                UUID.randomUUID(), TENANT, COMMUNITY, id, owner);
        return id;
    }

    @Test
    void staffChatTotalsIncludeFutureDueAndAllBillsBeyondTheDisplayedNumbers() {
        // Overlapping periods on the same unit exercise both complete totals and cross-bill deduplication.
        seed.update("""
                INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,
                    unpaid_amount,period_start,period_end,due_date,status)
                SELECT gen_random_uuid(),?,?,?,'T03-'||i,'PROPERTY_FEE',3.00,1.00,2.00,
                    DATE '2026-03-01'-i,DATE '2026-03-31',
                    CASE WHEN i=0 THEN DATE '2026-04-21' ELSE DATE '2026-04-05' END,'PARTIALLY_PAID'
                FROM generate_series(0,100) i
                """, TENANT, COMMUNITY, UNIT);
        var transaction = new TransactionTemplate(transactions);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setReadOnly(true);
        var month = java.time.YearMonth.of(2026, 3);
        var date = LocalDate.of(2026, 4, 20);
        TenantContext.set(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        try {
            var all = transaction.execute(tx -> staffUnpaid.read(month, date, null));
            assertNotNull(all);
            assertEquals(101, all.bills());
            assertEquals(1, all.people());
            assertEquals("202.00", all.amount());
            assertEquals(100, all.billNos().size());
            var lastPage = transaction.execute(tx -> drill.choices(month, date, null, PRIMARY_OWNER, 100, 10));
            assertNotNull(lastPage);
            assertEquals(101, lastPage.total());
            assertEquals(1, lastPage.items().size());
            var groups = transaction.execute(tx -> drill.payers(month, date, null, 0, 10));
            assertNotNull(groups);
            assertEquals(101, groups.items().get(0).bills());
            assertEquals("202.00", groups.items().get(0).amount());
            var late = transaction.execute(tx -> staffUnpaid.read(month, date, 15));
            assertNotNull(late);
            assertEquals(100, late.bills());
            assertEquals("200.00", late.amount());
            seed.update("UPDATE property_owner_binding SET effective_to=CURRENT_DATE WHERE unit_id=? AND is_primary_payer", UNIT);
            var unassigned = transaction.execute(tx -> staffUnpaid.read(month, date, 15));
            assertNotNull(unassigned);
            assertEquals(0, unassigned.people());
            assertEquals(100, unassigned.unassignedBills());
            assertEquals("200.00", unassigned.unassignedAmount());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listArrearsFiltersByFeeTypeUnitIdPeriodAndMinArrearsDays() throws Exception {
        UUID billProp = insertConfirmedBill("BILL-AR-0001", 1000, "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-31");
        UUID billPark = insertConfirmedBill("BILL-AR-0002", 300, "2026-01-01", "2026-01-31", "PARKING_FEE", "2026-01-31");
        UUID billFeb = insertConfirmedBill("BILL-AR-0003", 500, "2026-02-01", "2026-02-28", "PROPERTY_FEE", "2026-02-28");

        Auth manager = loginInternal("manager");

        // No filters → 3 arrears bills (all PROPERTY_FEE + PARKING_FEE, past due, unpaid)
        JsonNode all = json(mockMvc.perform(get("/api/v1/billing/arrears").with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(3, all.get("total").asLong());

        // feeType=PROPERTY_FEE → exclude PARKING_FEE
        JsonNode propOnly = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("feeType", "PROPERTY_FEE").with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, propOnly.get("total").asLong());

        // unitId=UNIT → all3 overdue bills for this unit
        JsonNode unitOnly = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("unitId", UNIT.toString()).with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(3, unitOnly.get("total").asLong());

        // period: only January bills (periodEnd >= 2026-01-01 AND periodStart <= 2026-01-31)
        JsonNode janOnly = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-01-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, janOnly.get("total").asLong());

        // minArrearsDays=20 → none qualify (oldest bill is ~204 days old but this tests the filter is applied)
        JsonNode minDays = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("minArrearsDays", "99999").with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, minDays.get("total").asLong());

        // Combined filters: feeType + period → only PROPERTY_FEE in January
        JsonNode combined = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("feeType", "PROPERTY_FEE")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-01-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, combined.get("total").asLong());
        assertEquals(billProp.toString(), combined.get("items").get(0).get("billId").asText());
    }

    @Test
    void arrearsStageCountsUseFullFilteredSetAndShanghaiToday() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        int[] days = {1, 6, 7, 14, 15, 29, 30};
        for (int day : days) {
            String date = today.minusDays(day).toString();
            insertConfirmedBill("STAGE-" + day, 100, date, date, "PROPERTY_FEE", date);
        }
        String todayText = today.toString();
        insertConfirmedBill("NOT-DUE", 100, todayText, todayText, "PROPERTY_FEE", todayText);
        Auth manager = loginInternal("manager");

        JsonNode page = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("limit", "2").with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(todayText, page.get("asOfDate").asText());
        assertEquals(7, page.get("total").asLong());
        assertEquals(2, page.get("items").size());
        assertEquals(2, page.get("stageCounts").get("days1To6").asLong());
        assertEquals(2, page.get("stageCounts").get("days7To14").asLong());
        assertEquals(2, page.get("stageCounts").get("days15To29").asLong());
        assertEquals(1, page.get("stageCounts").get("days30Plus").asLong());

        JsonNode filtered = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("minArrearsDays", "7").param("maxArrearsDays", "14")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, filtered.get("total").asLong());
        assertEquals(0, filtered.get("stageCounts").get("days1To6").asLong());
        assertEquals(2, filtered.get("stageCounts").get("days7To14").asLong());
        assertEquals(0, filtered.get("stageCounts").get("days15To29").asLong());
        mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("minArrearsDays", "15").param("maxArrearsDays", "14")
                        .with(auth(manager)))
                .andExpect(status().isBadRequest());
    }

    // ── 2. ownerAccountId filters by current primary payer ────────────────────

    @Test
    void ownerAccountIdFiltersByPrimaryPayerBinding() throws Exception {
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "2栋", "B2");
        UUID unit2 = UUID.randomUUID();
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                unit2, TENANT, COMMUNITY, building, "2-201", 80.00);
        UUID unit2Owner = UUID.randomUUID();
        insertOwner(unit2Owner, UUID.randomUUID(), "13800002001", "单元2业主");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, unit2, unit2Owner, true);

        UUID bill1 = insertConfirmedBill("BILL-OWN-0001", 500, "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-31");
        UUID bill2 = insertConfirmedBillToUnit("BILL-OWN-0002", unit2, 300, "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-31");

        Auth manager = loginInternal("manager");

        // PRIMARY_OWNER is primary payer of UNIT only → 1 bill
        JsonNode primary = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("ownerAccountId", PRIMARY_OWNER.toString()).with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, primary.get("total").asLong());
        assertEquals(bill1.toString(), primary.get("items").get(0).get("billId").asText());

        // SECONDARY_OWNER is NOT primary payer of any unit → 0 bills
        JsonNode secondary = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("ownerAccountId", SECONDARY_OWNER.toString()).with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, secondary.get("total").asLong());

        // unit2Owner is primary payer of unit2 → 1 bill
        JsonNode unit2Payer = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("ownerAccountId", unit2Owner.toString()).with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, unit2Payer.get("total").asLong());
        assertEquals(bill2.toString(), unit2Payer.get("items").get(0).get("billId").asText());
    }

    // ── 3. Collection rate stats complete sample ──────────────────────────────

    @Test
    void collectionRateStatsWithMixedBillStates() throws Exception {
        // Confirmed PAID: amount=1000, paidAmount=1000
        UUID billPaid = insertConfirmedBillToUnit("BILL-STATS-0001", UNIT, 1000,
                "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-15");
        seed.update("UPDATE bill SET paid_amount=1000, unpaid_amount=0, status='PAID' WHERE id=?", billPaid);

        // Confirmed PARTIALLY_PAID: amount=800, paidAmount=400
        UUID billPartial = insertConfirmedBillToUnit("BILL-STATS-0002", UNIT, 800,
                "2026-02-01", "2026-02-28", "PROPERTY_FEE", "2026-02-15");
        seed.update("UPDATE bill SET paid_amount=400, unpaid_amount=400, status='PARTIALLY_PAID' WHERE id=?", billPartial);

        // Confirmed CANCELLED: amount=500 (excluded from confirmedAmount)
        UUID billCancelled = insertConfirmedBillToUnit("BILL-STATS-0003", UNIT, 500,
                "2026-01-01", "2026-01-31", "PARKING_FEE", "2026-01-15");
        seed.update("UPDATE bill SET status='CANCELLED', cancelled_at=NOW(), cancelled_reason='测试' WHERE id=?", billCancelled);

        // Confirmed not yet due: amount=600, due_date in future relative to stats period
        insertConfirmedBillToUnit("BILL-STATS-0004", UNIT, 600,
                "2026-03-01", "2026-03-31", "PROPERTY_FEE", "2026-12-31");

        // Register a payment with paid_at inside the stats period → counts as cashReceivedAmount
        Auth finance = loginInternal("finance");
        // billPartial is PARTIALLY_PAID with unpaid=400; allocate 300 (不缴清，保持 PARTIALLY_PAID)
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "stats-payment-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":300,\"paidAt\":\"2026-03-15T09:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":[{\"billId\":\"" + billPartial + "\",\"amount\":300}]}"))
                .andExpect(status().isCreated());

        // Stats period covers Jan–Jun 2026, today is 2026-08-23
        // confirmedAmount = 1000 + 800 = 1800 (due_date<=today filter excludes billNotDue)
        // collectedAmount = 1000 (billPaid) + 700 (billPartial: 400 original + 300 payment) = 1700
        // rate = 1700 / 1800 * 100 = 94.44
        // notDueAmount = 600 (due_date 2026-12-31 > today)
        // cancelledAmount = 500
        // cashReceivedAmount = 300 (only the payment with paid_at=2026-03-15)

        Auth manager = loginInternal("manager");
        JsonNode stats = json(mockMvc.perform(get("/api/v1/billing/stats/collection-rate")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-06-30")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());

        assertEquals("1800", stats.get("confirmedAmount").asText());
        assertEquals("1700", stats.get("collectedAmount").asText());
        assertEquals("94.44", stats.get("rate").asText());
        assertEquals("300", stats.get("cashReceivedAmount").asText());
        assertEquals("500", stats.get("cancelledAmount").asText());
        assertEquals("600", stats.get("notDueAmount").asText());
    }

    // ── 4. CANCELLED not in denominator ──────────────────────────────────────

    @Test
    void cancelledBillExcludedFromConfirmedAmount() throws Exception {
        // PAID bill: amount=200, due_date in past
        UUID billPaid = insertConfirmedBillToUnit("BILL-CANCEL-0001", UNIT, 200,
                "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-15");
        seed.update("UPDATE bill SET paid_amount=200, unpaid_amount=0, status='PAID' WHERE id=?", billPaid);

        // CANCELLED bill: amount=500
        UUID billCancelled = insertConfirmedBillToUnit("BILL-CANCEL-0002", UNIT, 500,
                "2026-01-01", "2026-01-31", "PARKING_FEE", "2026-01-15");
        seed.update("UPDATE bill SET status='CANCELLED', cancelled_at=NOW(), cancelled_reason='生成错误' WHERE id=?", billCancelled);

        Auth manager = loginInternal("manager");
        JsonNode stats = json(mockMvc.perform(get("/api/v1/billing/stats/collection-rate")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-12-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());

        // confirmedAmount=200 (only PAID bill), cancelledAmount=500
        assertEquals("200", stats.get("confirmedAmount").asText());
        assertEquals("500", stats.get("cancelledAmount").asText());
        // rate may be "100" or "100.0" depending on stripTrailingZeros
        assertEquals(100, stats.get("rate").asDouble(), 0.01); // 200/200*100 = 100
    }

    // ── 5. arrearsDays calculation ───────────────────────────────────────────

    @Test
    void arrearsDaysCalculatedFromDueDate() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        LocalDate due10 = today.minusDays(10);
        UUID billId = insertConfirmedBillToUnit("BILL-DAYS-0001", UNIT, 300,
                "2026-07-01", "2026-07-31", "PROPERTY_FEE", due10.toString());

        Auth manager = loginInternal("manager");
        JsonNode result = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("minArrearsDays", "10").with(auth(manager)))
                .andExpect(status().isOk()).andReturn());

        assertEquals(1, result.get("total").asLong());
        assertEquals(billId.toString(), result.get("items").get(0).get("billId").asText());
        assertEquals(10, result.get("items").get(0).get("arrearsDays").asInt());

        // Bill with due_date=8 days ago: arrearsDays=8, should not appear with minArrearsDays=10
        LocalDate due8 = today.minusDays(8);
        insertConfirmedBillToUnit("BILL-DAYS-0002", UNIT, 200,
                "2026-08-01", "2026-08-31", "PROPERTY_FEE", due8.toString());

        JsonNode filtered = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("minArrearsDays", "10").with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, filtered.get("total").asLong()); // only the 10-day bill
    }

    // ── 6. Cash received uses paid_at not period ─────────────────────────────

    @Test
    void cashReceivedUsesPaidAtNotBillPeriod() throws Exception {
        UUID bill1 = insertConfirmedBillToUnit("BILL-CASH-0001", UNIT, 300,
                "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-15");

        Auth finance = loginInternal("finance");

        // Payment A: paid_at = 2026-03-15 (inside stats period Jan–Jun) → counted
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "cash-in-period")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":150,\"paidAt\":\"2026-03-15T10:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":[{\"billId\":\"" + bill1 + "\",\"amount\":150}]}"))
                .andExpect(status().isCreated());

        // Payment B: paid_at = 2026-07-01 (outside stats period Jan–Jun) → NOT counted
        UUID bill2 = insertConfirmedBillToUnit("BILL-CASH-0002", UNIT, 200,
                "2026-02-01", "2026-02-28", "PROPERTY_FEE", "2026-02-15");
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "cash-out-period")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":200,\"paidAt\":\"2026-07-01T10:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":[{\"billId\":\"" + bill2 + "\",\"amount\":200}]}"))
                .andExpect(status().isCreated());

        Auth manager = loginInternal("manager");
        JsonNode stats = json(mockMvc.perform(get("/api/v1/billing/stats/collection-rate")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-06-30")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());

        // cashReceivedAmount = 150 (only the payment with paid_at in period)
        // The 200 payment with paid_at outside period is NOT counted
        assertEquals("150", stats.get("cashReceivedAmount").asText());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private void insertInternal(String username, String role) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                id, TENANT, COMMUNITY, username, username, passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), id, TENANT, role);
    }

    @Test
    void trendGroupsShanghaiMonthsWithoutDuplicatingAllocationsOrAdjustments() throws Exception {
        UUID firstBill = insertConfirmedBill("TREND-1", 1000, "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-31");
        UUID secondBill = insertConfirmedBill("TREND-2", 1000, "2026-01-01", "2026-01-31", "PARKING_FEE", "2026-01-31");
        UUID payment = trendPayment("100.03", "2026-01-31T16:00:00Z", "CASH");
        // 同笔多分配、多调整；聚合金额不能乘上联表行数。
        for (UUID bill : java.util.List.of(firstBill, secondBill)) {
            seed.update("INSERT INTO payment_allocation(id,tenant_id,community_id,payment_id,bill_id,amount) VALUES(?,?,?,?,?,?)",
                    UUID.randomUUID(), TENANT, COMMUNITY, payment, bill, new java.math.BigDecimal("50"));
        }
        seed.update("INSERT INTO payment_adjustment(id,tenant_id,community_id,payment_id,bill_id,type,amount,reason,created_at) VALUES(?,?,?,?,?,'REVERSAL',?,'测试',?)",
                UUID.randomUUID(), TENANT, COMMUNITY, payment, firstBill, new java.math.BigDecimal("10.01"),
                java.sql.Timestamp.from(java.time.Instant.parse("2026-03-01T00:00:00Z")));
        seed.update("INSERT INTO payment_adjustment(id,tenant_id,community_id,payment_id,bill_id,type,amount,reason) VALUES(?,?,?,?,?,'CORRECTION',?,'测试')",
                UUID.randomUUID(), TENANT, COMMUNITY, payment, secondBill, new java.math.BigDecimal("20.02"));
        trendPayment("5.01", "2026-01-31T15:59:59Z", "BANK_TRANSFER");
        trendPayment("999", "2026-02-28T16:00:00Z", "OTHER");
        JsonNode result = trend("2026-01", "2026-02", loginInternal("finance"));
        assertEquals("5.01", result.get("monthlyReceipts").get(0).get("amounts").get("registeredAmount").asText());
        JsonNode february = result.get("monthlyReceipts").get(1);
        assertEquals("2026-02", february.get("month").asText());
        assertEquals("100.03", february.get("amounts").get("registeredAmount").asText());
        assertEquals("30.03", february.get("amounts").get("adjustedAmount").asText());
        assertEquals("70", february.get("amounts").get("netAmount").asText());
        assertEquals("105.04", result.get("totals").get("registeredAmount").asText());
        assertEquals("75.01", result.get("totals").get("netAmount").asText());
        assertEquals("105.04", result.get("collectionRate").get("cashReceivedAmount").asText());
        assertEquals(5, result.get("channels").size());
        assertEquals("CASH", result.get("channels").get(0).get("method").asText());
        assertEquals("0", result.get("channels").get(4).get("amounts").get("registeredAmount").asText());
        assertEquals("2000", result.get("collectionRate").get("confirmedAmount").asText());
        assertEquals("0", result.get("collectionRate").get("collectedAmount").asText());
    }

    @Test
    void trendDefaultsToSixShanghaiMonthsAndPadsZeros() throws Exception {
        JsonNode result = json(mockMvc.perform(get("/api/v1/billing/stats/trend").with(auth(loginInternal("manager"))))
                .andExpect(status().isOk()).andReturn());
        java.time.YearMonth end = java.time.YearMonth.from(java.time.Instant.parse(result.get("asOf").asText())
                .atZone(java.time.ZoneId.of("Asia/Shanghai")));
        assertEquals(end.toString(), result.get("endMonth").asText());
        assertEquals(end.minusMonths(5).toString(), result.get("startMonth").asText());
        assertEquals(6, result.get("monthlyReceipts").size());
        assertEquals("Asia/Shanghai", result.get("timeZone").asText());
        assertEquals("0", result.get("totals").get("registeredAmount").asText());
        assertEquals("0", result.get("collectionRate").get("rate").asText());
        for (JsonNode month : result.get("monthlyReceipts")) {
            assertEquals("0", month.get("amounts").get("netAmount").asText());
        }
        assertEquals(12, trend("2026-01", "2026-12", loginInternal("finance")).get("monthlyReceipts").size());
        assertEquals(1, trend("2026-01", "2026-01", loginInternal("finance")).get("monthlyReceipts").size());
    }

    @Test
    void trendRejectsInvalidUnboundedOrIncompleteRanges() throws Exception {
        Auth manager = loginInternal("manager");
        for (String[] range : new String[][]{{"2026-01","2027-01"},{"2026-02","2026-01"},{"2026-13","2026-13"},
                {"2026-1","2026-02"},{"0000-01","0000-01"},{"2026-01",""}}) {
            var request = get("/api/v1/billing/stats/trend").param("startMonth", range[0]).with(auth(manager));
            if (!range[1].isEmpty()) request.param("endMonth", range[1]);
            mockMvc.perform(request).andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/billing/stats/trend").param("endMonth","2026-01").with(auth(manager)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void trendUsesInclusiveShanghaiStartAndExcludesRecordsAfterAsOf() throws Exception {
        UUID original = trendPayment("0.01", "2025-12-31T16:00:00Z", "WECHAT");
        UUID bill = insertConfirmedBill("TREND-ASOF", 1, "2026-01-01", "2026-01-31", "PROPERTY_FEE", "2026-01-31");
        // 未来调整不能提前扣减原收款，即使付款月份落在查询范围内。
        seed.update("INSERT INTO payment_adjustment(id,tenant_id,community_id,payment_id,bill_id,type,amount,reason,created_at) VALUES(?,?,?,?,?,'REVERSAL',?,'未来调整测试',?)",
                UUID.randomUUID(), TENANT, COMMUNITY, original, bill, new java.math.BigDecimal("0.01"),
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(86400)));
        trendPayment("999", "2025-12-31T15:59:59Z", "ALIPAY");
        UUID future = trendPayment("999", "2026-01-15T00:00:00Z", "OTHER");
        seed.update("UPDATE payment SET created_at=? WHERE id=?",
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(86400)), future);
        JsonNode result = trend("2026-01", "2026-01", loginInternal("manager"));
        assertEquals("0.01", result.get("totals").get("registeredAmount").asText());
        assertEquals("0", result.get("totals").get("adjustedAmount").asText());
        assertEquals("0.01", result.get("totals").get("netAmount").asText());
        assertEquals("0.01", result.get("channels").get(2).get("amounts").get("registeredAmount").asText());
        assertEquals("0", result.get("channels").get(3).get("amounts").get("registeredAmount").asText());
    }

    @Test
    void trendRejectsAnonymousAndCustomerService() throws Exception {
        mockMvc.perform(get("/api/v1/billing/stats/trend")).andExpect(status().isUnauthorized());
        insertInternal("service", "ROLE-002");
        mockMvc.perform(get("/api/v1/billing/stats/trend").with(auth(loginInternal("service"))))
                .andExpect(status().isForbidden());
        insertInternal("repair", "ROLE-004");
        mockMvc.perform(get("/api/v1/billing/stats/trend").with(auth(loginInternal("repair"))))
                .andExpect(status().isForbidden());
    }

    private UUID trendPayment(String amount, String paidAt, String method) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO payment(id,tenant_id,community_id,amount,paid_at,method) VALUES(?,?,?,?,?,?)",
                id, TENANT, COMMUNITY, new java.math.BigDecimal(amount),
                java.sql.Timestamp.from(java.time.Instant.parse(paidAt)), method);
        return id;
    }

    private JsonNode trend(String start, String end, Auth account) throws Exception {
        return json(mockMvc.perform(get("/api/v1/billing/stats/trend").param("startMonth", start)
                        .param("endMonth", end).with(auth(account)))
                .andExpect(status().isOk()).andReturn());
    }

    private void insertOwner(UUID ownerId, UUID contactId, String phone, String name) {
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contactId, TENANT, COMMUNITY, name, phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                ownerId, TENANT, COMMUNITY, contactId, phone, passwordEncoder.encode(OWNER_PASSWORD));
    }

    private UUID insertConfirmedBill(String no, long amount, String periodStart, String periodEnd,
                                     String feeType, String dueDate) {
        return insertConfirmedBillToUnit(no, UNIT, amount, periodStart, periodEnd, feeType, dueDate);
    }

    private UUID insertConfirmedBillToUnit(String no, UUID unitId, long amount, String periodStart,
                                           String periodEnd, String feeType, String dueDate) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'CONFIRMED_UNPAID',NOW(),0)",
                id, TENANT, COMMUNITY, unitId, no, feeType, amount, 0L, amount,
                Date.valueOf(periodStart), Date.valueOf(periodEnd), Date.valueOf(dueDate));
        return id;
    }

    private record Auth(String session, String xsrf) { }

    private Auth loginInternal(String username) throws Exception {
        return login("/api/v1/auth/internal/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + INTERNAL_PASSWORD + "\"}");
    }

    private Auth login(String url, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor auth(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf()); return request;
        };
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
