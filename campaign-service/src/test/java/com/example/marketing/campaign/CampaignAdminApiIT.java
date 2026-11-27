package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.campaign.infrastructure.redis.RedisKeys;
import com.example.marketing.campaign.support.AdminApi;
import com.example.marketing.campaign.support.AdminApi.Response;
import com.example.marketing.campaign.support.IntegrationTestBase;
import com.example.marketing.campaign.support.AudienceStub;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Admin campaign API end to end: CRUD, review flow, roles, idempotency, preheat and audit (PRD CMP-001~009).
 */
class CampaignAdminApiIT extends IntegrationTestBase {

    private static final String BASE = "/api/v1/admin/campaigns";

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private AdminApi api;

    @BeforeEach
    void setUp() {
        api = new AdminApi(rest);
    }

    @AfterEach
    void tearDown() {
        AudienceStub.referencesUnavailable();
    }

    private static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static Map<String, Object> validDraft(String name) {
        Instant now = Instant.now();
        return AdminApi.couponClaim(name, now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(2)));
    }

    private String create(Map<String, Object> request) {
        Response created = api.post(BASE, "op-1", "OPERATOR", request);
        assertThat(created.status()).as(created.toString()).isEqualTo(200);
        return created.read("$.data.id");
    }

    private Response action(String id, String action, String adminId, String role, Object body) {
        return api.post(BASE + "/" + id + "/" + action, adminId, role, body);
    }

    private String submittedCampaign() {
        String id = create(validDraft(uniqueName("flow")));
        Response submitted = action(id, "submit", "op-1", "OPERATOR", null);
        assertThat(submitted.status()).as(submitted.toString()).isEqualTo(200);
        return id;
    }

    @Test
    void draftCrud() {
        String name = uniqueName("crud");
        String id = create(validDraft(name));

        Response detail = api.get(BASE + "/" + id, "op-2", "OPERATOR");
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.<String>read("$.data.status")).isEqualTo("DRAFT");
        assertThat(detail.<String>read("$.data.createdBy")).isEqualTo("op-1");
        assertThat(detail.<Integer>read("$.data.version")).isZero();
        assertThat(detail.<String>read("$.data.prizes[0].id")).matches("\\d+");
        assertThat(detail.<String>read("$.data.startAt")).endsWith("+08:00");
        assertThat(detail.<Object>read("$.data.prizes[0].remainingRealtime")).isNull();

        Map<String, Object> update = new LinkedHashMap<>(validDraft(name + "-v2"));
        update.put("version", 0);
        Response updated = api.call(HttpMethod.PUT, BASE + "/" + id, "op-1", "OPERATOR", update);
        assertThat(updated.status()).as(updated.toString()).isEqualTo(200);
        assertThat(updated.<String>read("$.data.name")).isEqualTo(name + "-v2");
        assertThat(updated.<Integer>read("$.data.version")).isEqualTo(1);

        Response stale = api.call(HttpMethod.PUT, BASE + "/" + id, "op-1", "OPERATOR", update);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo(90006);

        Map<String, Object> noVersion = validDraft(name);
        assertThat(api.call(HttpMethod.PUT, BASE + "/" + id, "op-1", "OPERATOR", noVersion).code()).isEqualTo(90000);

        Response list = api.get(BASE + "?keyword=" + name + "-v2&status=DRAFT", "op-1", "OPERATOR");
        assertThat(list.<Integer>read("$.data.total")).isEqualTo(1);
        assertThat(list.<String>read("$.data.items[0].id")).isEqualTo(id);
        assertThat(list.<Integer>read("$.data.items[0].prizeCount")).isEqualTo(1);
        assertThat(api.get(BASE + "?keyword=" + name + "-v2&status=RUNNING", "op-1", "OPERATOR")
                .<Integer>read("$.data.total")).isZero();
        // LIKE wildcards in the keyword are literal ("_" would otherwise match every name)
        assertThat(api.get(BASE + "?keyword=_", "op-1", "OPERATOR").<Integer>read("$.data.total")).isZero();

        assertThat(api.call(HttpMethod.DELETE, BASE + "/" + id, "op-1", "OPERATOR", null).status()).isEqualTo(200);
        Response gone = api.get(BASE + "/" + id, "op-1", "OPERATOR");
        assertThat(gone.status()).isEqualTo(404);
        assertThat(gone.code()).isEqualTo(10001);
    }

    @Test
    void identityAndRolesAreEnforced() {
        Response anonymous = api.get(BASE, null, null);
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(anonymous.code()).isEqualTo(90001);

        String id = submittedCampaign();
        Response operatorApprove = action(id, "approve", "op-2", "OPERATOR", null);
        assertThat(operatorApprove.status()).isEqualTo(403);
        assertThat(operatorApprove.code()).isEqualTo(90002);

        assertThat(api.get("/api/v1/admin/audit-logs", "approver-1", "APPROVER").status()).isEqualTo(403);
    }

    @Test
    void formatValidationOnSave() {
        Map<String, Object> request = new LinkedHashMap<>(validDraft(""));
        request.put("prizes", List.of(Map.of("name", "p", "stockTotal", 0)));
        Response response = api.post(BASE, "op-1", "OPERATOR", request);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo(90000);
        assertThat(response.<List<String>>read("$.data[*].field")).contains("name", "prizes[0].stockTotal");
    }

    @Test
    void incompleteDraftCanBeSavedButNotSubmitted() {
        Map<String, Object> minimal = Map.of("name", uniqueName("minimal"), "playType", "LOTTERY");
        String id = create(minimal);

        Response submit = action(id, "submit", "op-1", "OPERATOR", null);

        assertThat(submit.status()).isEqualTo(400);
        assertThat(submit.code()).isEqualTo(10004);
        assertThat(submit.<List<String>>read("$.data[*].field"))
                .containsExactlyInAnyOrder("startAt", "endAt", "limits.total", "prizes");
        assertThat(api.get(BASE + "/" + id, "op-1", "OPERATOR").<String>read("$.data.status")).isEqualTo("DRAFT");
    }

    @Test
    void approvePreheatsAndOfflineStopsTheCampaign() {
        String id = submittedCampaign();
        long campaignId = Long.parseLong(id);

        Response self = action(id, "approve", "op-1", "APPROVER", null);
        assertThat(self.status()).isEqualTo(403);
        assertThat(self.code()).isEqualTo(10005);

        Response approved = action(id, "approve", "approver-1", "APPROVER", null);
        assertThat(approved.status()).as(approved.toString()).isEqualTo(200);
        assertThat(approved.<String>read("$.data.status")).isEqualTo("PUBLISHED");
        assertThat(approved.<String>read("$.data.preheatStatus")).isEqualTo("DONE");

        Response detail = api.get(BASE + "/" + id, "op-1", "OPERATOR");
        String prizeId = detail.read("$.data.prizes[0].id");
        // Long values are JSON strings (JavaScript precision)
        assertThat(detail.<String>read("$.data.prizes[0].remainingRealtime")).isEqualTo("100");
        assertThat(detail.<Double>read("$.data.prizes[0].unitCost")).isEqualTo(100.0);
        assertThat(detail.<String>read("$.data.reviewedBy")).isEqualTo("approver-1");

        String meta = RedisKeys.meta(campaignId);
        assertThat(redis.<String, String>opsForHash().get(meta, "status")).isEqualTo("PUBLISHED");
        assertThat(redis.<String, String>opsForHash().get(meta, "limitTotal")).isEqualTo("1");
        assertThat(redis.<String, String>opsForHash().get(meta, "newCustomerOnly")).isEqualTo("1");
        assertThat(redis.<String, String>opsForHash().get(meta, "prizes")).contains("\"id\":\"" + prizeId + "\"")
                .contains("\"unitCostCents\":\"10000\"");
        assertThat(redis.opsForValue().get(RedisKeys.stock(campaignId, Long.parseLong(prizeId)))).isEqualTo("100");
        assertThat(redis.opsForValue().get(RedisKeys.budget(campaignId))).isEqualTo("1000000");
        // TTL = endAt + 7 days (endAt is 2 days away)
        assertThat(redis.getExpire(meta, TimeUnit.DAYS)).isBetween(8L, 9L);

        Response repeated = action(id, "approve", "approver-2", "APPROVER", null);
        assertThat(repeated.status()).as("approve is idempotent").isEqualTo(200);
        assertThat(repeated.<String>read("$.data.status")).isEqualTo("PUBLISHED");

        assertThat(action(id, "offline", "approver-1", "APPROVER", Map.of("reason", " ")).code()).isEqualTo(90000);
        Response offline = action(id, "offline", "approver-1", "APPROVER", Map.of("reason", "budget fraud"));
        assertThat(offline.status()).as(offline.toString()).isEqualTo(200);
        assertThat(offline.<String>read("$.data.status")).isEqualTo("OFFLINE");
        assertThat(redis.<String, String>opsForHash().get(meta, "status")).isEqualTo("OFFLINE");
        assertThat(action(id, "offline", "approver-1", "APPROVER", Map.of("reason", "again")).status())
                .as("repeated offline is idempotent").isEqualTo(200);
        assertThat(action(id, "submit", "op-1", "OPERATOR", null).code()).isEqualTo(10002);

        Response logs = api.get(BASE + "/" + id + "/status-logs", "op-1", "OPERATOR");
        assertThat(logs.<List<String>>read("$.data[*].action")).containsExactly("SUBMIT", "APPROVE", "OFFLINE");
        assertThat(logs.<String>read("$.data[2].reason")).isEqualTo("budget fraud");

        Response audit = api.get("/api/v1/admin/audit-logs?resourceType=CAMPAIGN&resourceId=" + id, "admin-1",
                "ADMIN");
        assertThat(audit.status()).isEqualTo(200);
        assertThat(audit.<List<String>>read("$.data.items[*].action")).containsExactly("CAMPAIGN_OFFLINE",
                "CAMPAIGN_APPROVE", "CAMPAIGN_SUBMIT", "CAMPAIGN_CREATE");
        assertThat(audit.<String>read("$.data.items[0].detail.reason")).isEqualTo("budget fraud");
        assertThat(audit.<String>read("$.data.items[0].actorId")).isEqualTo("approver-1");
    }

    @Test
    void rejectAndWithdrawReturnToDraft() {
        String id = submittedCampaign();

        assertThat(action(id, "reject", "approver-1", "APPROVER", Map.of()).code()).isEqualTo(90000);
        Response rejected = action(id, "reject", "approver-1", "APPROVER", Map.of("reason", "dates are wrong"));
        assertThat(rejected.<String>read("$.data.status")).isEqualTo("DRAFT");
        assertThat(api.get(BASE + "/" + id, "op-1", "OPERATOR").<String>read("$.data.rejectReason"))
                .isEqualTo("dates are wrong");

        assertThat(action(id, "submit", "op-1", "OPERATOR", null).status()).isEqualTo(200);
        Response notSubmitter = action(id, "withdraw", "op-2", "OPERATOR", null);
        assertThat(notSubmitter.status()).isEqualTo(403);
        assertThat(notSubmitter.code()).isEqualTo(90002);
        assertThat(action(id, "withdraw", "op-1", "OPERATOR", null).<String>read("$.data.status"))
                .isEqualTo("DRAFT");
        assertThat(action(id, "withdraw", "op-1", "OPERATOR", null).status())
                .as("repeated withdraw is idempotent").isEqualTo(200);
        assertThat(action(id, "reject", "approver-1", "APPROVER", Map.of("reason", "x")).code())
                .as("reject is not the action that led to DRAFT").isEqualTo(10002);

        assertThat(api.get(BASE + "/" + id + "/status-logs", "op-1", "OPERATOR").<List<String>>read("$.data[*].action"))
                .containsExactly("SUBMIT", "REJECT", "SUBMIT", "WITHDRAW");
    }

    @Test
    void audienceThresholdLocksTheAudienceOnSubmitAndReleasesIt() {
        Map<String, Object> request = new LinkedHashMap<>(validDraft(uniqueName("audience")));
        request.put("eligibility", Map.of("newCustomerOnly", false, "audienceId", "1855000000000000001"));
        String id = create(request);

        AudienceStub.referencesUnavailable();
        Response unavailable = action(id, "submit", "op-1", "OPERATOR", null);
        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(unavailable.code()).isEqualTo(10010);
        assertThat(api.get(BASE + "/" + id, "op-1", "OPERATOR").<String>read("$.data.status")).isEqualTo("DRAFT");

        AudienceStub.rejectsLock(409, 20011, "Audience is disabled");
        Response disabled = action(id, "submit", "op-1", "OPERATOR", null);
        assertThat(disabled.status()).isEqualTo(400);
        assertThat(disabled.code()).isEqualTo(10004);
        assertThat(disabled.<String>read("$.data[0].field")).isEqualTo("eligibility.audienceId");
        assertThat(disabled.<String>read("$.data[0].message")).contains("20011");

        AudienceStub.locksStaticSnapshot(1856000000000000009L);
        assertThat(action(id, "submit", "op-1", "OPERATOR", null).status()).isEqualTo(200);
        Response detail = api.get(BASE + "/" + id, "op-1", "OPERATOR");
        assertThat(detail.<String>read("$.data.eligibility.audienceType")).isEqualTo("STATIC");
        assertThat(detail.<String>read("$.data.eligibility.audienceSnapshotId")).isEqualTo("1856000000000000009");

        assertThat(action(id, "approve", "approver-1", "APPROVER", null).status()).isEqualTo(200);
        assertThat(action(id, "offline", "approver-1", "APPROVER", Map.of("reason", "done")).status()).isEqualTo(200);
        assertThat(AudienceStub.released()).contains("CAMPAIGN/" + id);
    }

    @Test
    void dynamicAudienceLocksTheCurrentVersion() {
        Map<String, Object> request = new LinkedHashMap<>(validDraft(uniqueName("dynamic")));
        request.put("eligibility", Map.of("newCustomerOnly", false, "audienceId", "1855000000000000002"));
        String id = create(request);

        AudienceStub.locksDynamicVersion(3);
        assertThat(action(id, "submit", "op-1", "OPERATOR", null).status()).isEqualTo(200);
        Response detail = api.get(BASE + "/" + id, "op-1", "OPERATOR");
        assertThat(detail.<String>read("$.data.eligibility.audienceType")).isEqualTo("DYNAMIC");
        assertThat(detail.<Integer>read("$.data.eligibility.audienceVersion")).isEqualTo(3);

        // sent back and deleted: the reference must not keep blocking the audience
        assertThat(action(id, "reject", "approver-1", "APPROVER", Map.of("reason", "no")).status()).isEqualTo(200);
        assertThat(api.call(HttpMethod.DELETE, BASE + "/" + id, "op-1", "OPERATOR", null).status()).isEqualTo(200);
        assertThat(AudienceStub.released()).contains("CAMPAIGN/" + id);
    }

    @Test
    void createWithIdempotencyKeyRunsOnce() {
        String name = uniqueName("idem");
        Map<String, String> key = Map.of("Idempotency-Key", "create-" + UUID.randomUUID());
        Response first = api.call(HttpMethod.POST, BASE, "op-1", "OPERATOR", validDraft(name), key);
        Response second = api.call(HttpMethod.POST, BASE, "op-1", "OPERATOR", validDraft(name), key);

        assertThat(first.status()).isEqualTo(200);
        assertThat(second.<String>read("$.data.id")).isEqualTo(first.<String>read("$.data.id"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE name = ?", Integer.class, name))
                .isEqualTo(1);

        Response badKey = api.call(HttpMethod.POST, BASE, "op-1", "OPERATOR", validDraft(name),
                Map.of("Idempotency-Key", "bad key!"));
        assertThat(badKey.code()).isEqualTo(90008);
    }

    @Test
    void internalBrief() {
        String name = uniqueName("brief");
        String id = create(validDraft(name));

        Response brief = api.get("/internal/v1/campaigns/" + id + "/brief", null, null);

        assertThat(brief.status()).isEqualTo(200);
        assertThat(brief.<String>read("$.data.name")).isEqualTo(name);
        assertThat(brief.<String>read("$.data.status")).isEqualTo("DRAFT");
        assertThat(api.get("/internal/v1/campaigns/1/brief", null, null).code()).isEqualTo(10001);
    }

    @Test
    void concurrentApprovalsApplyOnce() throws Exception {
        String id = submittedCampaign();
        int approvers = 8;
        ExecutorService executor = Executors.newFixedThreadPool(approvers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Response>> results = new ArrayList<>();
            for (int i = 0; i < approvers; i++) {
                String approver = "approver-" + i;
                Callable<Response> call = () -> {
                    start.await();
                    return action(id, "approve", approver, "APPROVER", null);
                };
                results.add(executor.submit(call));
            }
            start.countDown();
            for (Future<Response> result : results) {
                Response response = result.get(60, TimeUnit.SECONDS);
                // the winner and late idempotent repeats get 200; requests that raced the winner get 409
                assertThat(response.status()).as(response.toString()).isIn(200, 409);
            }
        } finally {
            executor.shutdownNow();
        }

        Integer approvals = jdbc.queryForObject(
                "SELECT COUNT(*) FROM campaign_status_log WHERE campaign_id = ? AND action = 'APPROVE'",
                Integer.class, Long.parseLong(id));
        assertThat(approvals).isEqualTo(1);
        Integer events = jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_message WHERE msg_key = ?", Integer.class, id + ":PUBLISHED");
        assertThat(events).isEqualTo(1);
    }
}
