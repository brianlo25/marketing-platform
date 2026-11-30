package com.example.marketing.reach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.reach.application.DispatchService;
import com.example.marketing.reach.application.TaskScheduler;
import com.example.marketing.reach.support.Api;
import com.example.marketing.reach.support.Api.Response;
import com.example.marketing.reach.support.IntegrationTestBase;
import com.example.marketing.reach.support.RemoteStub;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Scheduled batch reach end to end (PRD RCH-004～014, 6.10～6.18; docs/design/01-architecture.md section 3.6):
 * shards through the outbox and {@code MKT_REACH_DISPATCH}, in-app delivery, push with retries, rejections and
 * receipts, exactly-once sends under redelivery, pause / resume / cancel, the report and the read model.
 */
class ScheduledReachIT extends IntegrationTestBase {

    private static final Logger log = LoggerFactory.getLogger(ScheduledReachIT.class);

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TaskScheduler scheduler;
    @Autowired
    private DispatchService dispatch;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private ObjectMapper objectMapper;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(rest);
        // these tests are about dispatch, not quiet hours (which depend on the time of day)
        com.example.marketing.reach.support.ReachSettings.quietHoursOff(api);
    }

    @AfterEach
    void noLatency() {
        RemoteStub.sendLatency(0);
    }

    @Test
    void inAppBatchIsDeliveredOnceReportedAndSearchable() {
        List<Long> users = users(10_000);
        long audienceId = RemoteStub.staticAudience(users);
        String template = template("IN_APP", "{{campaignName}} 開搶", "Hi {{nickname}}，快來看看",
                "app://campaign/{{campaignId}}");
        String taskId = task("IN_APP", template, audienceId, Map.of("campaignName", "雙 11", "campaignId", "88"));
        assertThat(schedule(taskId).<String>read("$.data.status")).isEqualTo("SCHEDULED");

        long started = System.nanoTime();
        scheduler.runOnce();
        await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(500))
                .until(() -> count(taskId, "DELIVERED") == users.size());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        log.info("{} in-app messages delivered in {} ms", users.size(), elapsedMs);
        // PRD 7.1: 100,000 in 5 minutes locally (333/s); 10,000 here must stay well within that rate
        assertThat(elapsedMs).isLessThan(60_000);

        // IN_APP messages are DELIVERED when inserted and the shard is marked done right after, so the last shard
        // may still be finishing here: completion is the scheduler's next run, as it is with the periodic job
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).until(() -> {
            scheduler.runOnce();
            return "COMPLETED".equals(api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId, null)
                    .<String>read("$.data.status"));
        });
        assertThat(RemoteStub.released(audienceId, Long.parseLong(taskId))).isTrue();
        Response progress = api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId + "/executions",
                null);
        assertThat(progress.<Integer>read("$.data.shardTotal")).isEqualTo(20);
        assertThat(progress.<Integer>read("$.data.shardDone")).isEqualTo(20);

        Response report = api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId + "/report", null);
        assertThat(report.<Integer>read("$.data.targetCount")).isEqualTo(users.size());
        assertThat(report.<String>read("$.data.dispatched")).isEqualTo("10000");
        assertThat(report.<String>read("$.data.delivered")).isEqualTo("10000");
        assertThat(report.<Double>read("$.data.rates.deliveryRate")).isEqualTo(1.0);

        // inbox: rendered content with the tracking link; read = opened; other users cannot see it
        long user = users.get(42);
        Response inbox = api.app(HttpMethod.GET, "/api/v1/app/inbox", user);
        assertThat(inbox.<List<?>>read("$.data.items")).hasSize(1);
        assertThat(inbox.<String>read("$.data.items[0].content")).isEqualTo("Hi 用戶" + (user % 1000) + "，快來看看");
        String messageId = inbox.read("$.data.items[0].messageId");
        assertThat(inbox.<String>read("$.data.items[0].link")).isEqualTo("app://campaign/88?mkt_msg=" + messageId);
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/inbox/" + messageId + "/read", users.get(7)).code())
                .isEqualTo(30020);
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/inbox/" + messageId + "/read", user).code()).isZero();
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/inbox/" + messageId + "/read", user).code())
                .as("repeatable").isZero();
        assertThat(status(Long.parseLong(messageId))).isEqualTo("OPENED");

        // read model: every message reaches mkt_reach_record; search_after pages never repeat a message
        await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofSeconds(1)).until(() ->
                searchCount("/api/v1/admin/reach-records?taskId=" + taskId + "&status=DELIVERED&size=100")
                        >= users.size() - 1);
        Response first = api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId + "/messages?size=100",
                null);
        Response second = api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId
                + "/messages?size=100&cursor=" + first.read("$.data.nextCursor"), null);
        List<String> firstIds = first.read("$.data.items[*].messageId");
        List<String> secondIds = second.read("$.data.items[*].messageId");
        assertThat(firstIds).hasSize(100).doesNotContainAnyElementsOf(secondIds);
        await().atMost(Duration.ofSeconds(30)).until(() -> api.operator(HttpMethod.GET,
                "/api/v1/admin/reach-records?userId=" + user, null).<List<String>>read("$.data.items[*].status")
                .contains("OPENED"));
    }

    @Test
    void pushRetriesRejectionsAndReceiptsFollowTheRules() throws Exception {
        List<Long> users = users(300);
        // the stub rejects one in 97 users as an invalid push token (400): the special users must not be one
        List<Long> regular = users.stream().filter(u -> !RemoteStub.invalidToken(u)).toList();
        long noContact = regular.get(10);
        long flaky = regular.get(20);
        long hopeless = regular.get(30);
        RemoteStub.withoutContact(noContact);
        RemoteStub.failNext(flaky, 2);
        RemoteStub.failNext(hopeless, 10);
        long invalid = users.stream().filter(RemoteStub::invalidToken).findFirst().orElseThrow();
        long audienceId = RemoteStub.staticAudience(users);
        String template = template("APP_PUSH", "{{campaignName}}", "Hi {{nickname}}", "app://home");
        String taskId = task("APP_PUSH", template, audienceId, Map.of("campaignName", "週年慶"));
        schedule(taskId);

        scheduler.runOnce();
        // 1 s + 4 s + 16 s backoff for the hopeless one; everything else settles sooner
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500))
                .until(() -> count(taskId, "PENDING") == 0 && count(taskId, "SENT") + count(taskId, "FAILED")
                        + count(taskId, "SKIPPED") == users.size());

        assertThat(statusOf(taskId, noContact)).isEqualTo("SKIPPED");
        assertThat(skipReasonOf(taskId, noContact)).isEqualTo("NO_CONTACT");
        assertThat(statusOf(taskId, invalid)).as("400 is not retried").isEqualTo("FAILED");
        assertThat(RemoteStub.sends(messageOf(taskId, invalid))).isEqualTo(1);
        assertThat(statusOf(taskId, flaky)).isEqualTo("SENT");
        assertThat(RemoteStub.sends(messageOf(taskId, flaky))).as("2 failures + 1 success").isEqualTo(3);
        assertThat(statusOf(taskId, hopeless)).isEqualTo("FAILED");
        assertThat(RemoteStub.sends(messageOf(taskId, hopeless))).as("1 + 3 retries").isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT fail_reason FROM reach_message WHERE id = ?", String.class,
                messageOf(taskId, hopeless))).startsWith("retries exhausted");

        // receipts move a message forward only; a click before the delivery implies it
        List<Long> sentIds = jdbc.queryForList("SELECT id FROM reach_message WHERE task_id = ? AND status = 'SENT' "
                + "ORDER BY id LIMIT 3", Long.class, Long.parseLong(taskId));
        long a = sentIds.get(0);
        long b = sentIds.get(1);
        long c = sentIds.get(2);
        long ownerOfA = jdbc.queryForObject("SELECT user_id FROM reach_message WHERE id = ?", Long.class, a);
        receipt(a, "DELIVERED");
        receipt(b, "CLICKED");
        receipt(c, "DELIVERY_FAILED");
        await().atMost(Duration.ofSeconds(20)).alias("receipts applied")
                .conditionEvaluationListener(e -> log.info("receipts: a={} b={} c={}", status(a), status(b), status(c)))
                .until(() -> "DELIVERED".equals(status(a)) && "CLICKED".equals(status(b)) && "FAILED".equals(status(c)));
        receipt(b, "DELIVERED");
        receipt(a, "DELIVERED");
        Thread.sleep(1500);
        assertThat(status(b)).as("stale receipt ignored").isEqualTo("CLICKED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE id = ? AND sent_at IS NOT NULL "
                + "AND delivered_at IS NOT NULL AND opened_at IS NOT NULL AND clicked_at IS NOT NULL",
                Integer.class, b)).isEqualTo(1);

        // app open: only the owner
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/reach/messages/" + a + "/open", ownerOfA + 1).code())
                .isEqualTo(30020);
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/reach/messages/" + a + "/open", ownerOfA).code())
                .isZero();
        await().atMost(Duration.ofSeconds(20)).until(() -> "OPENED".equals(status(a)));

        Response report = api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId + "/report", null);
        assertThat(report.<String>read("$.data.skipped.NO_CONTACT")).isEqualTo("1");
        assertThat(Long.parseLong(report.read("$.data.failed"))).isEqualTo(count(taskId, "FAILED"));
    }

    @Test
    void redeliveredShardsSendEveryMessageOnce() throws Exception {
        List<Long> users = users(200);
        String taskId = task("APP_PUSH", template("APP_PUSH", "t", "c", null),
                RemoteStub.staticAudience(users), Map.of());
        schedule(taskId);
        RemoteStub.sendLatency(5);
        scheduler.runOnce();
        long executionId = jdbc.queryForObject("SELECT id FROM reach_execution WHERE task_id = ?", Long.class,
                Long.parseLong(taskId));
        // the listener is already processing shard 1; four more deliveries of the same shard race it
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> runs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            runs.add(pool.submit(() -> {
                start.await();
                return dispatch.process(Long.parseLong(taskId), executionId, 1, users);
            }));
        }
        start.countDown();
        for (Future<?> run : runs) {
            run.get(2, TimeUnit.MINUTES);
        }
        pool.shutdown();
        await().atMost(Duration.ofSeconds(60)).until(() -> count(taskId, "PENDING") == 0);

        List<Long> ids = jdbc.queryForList("SELECT id FROM reach_message WHERE task_id = ?", Long.class,
                Long.parseLong(taskId));
        assertThat(ids).as("one message per user").hasSize(users.size());
        assertThat(ids).allSatisfy(id -> assertThat(RemoteStub.sends(id)).as("message " + id).isLessThanOrEqualTo(1));
        assertThat(RemoteStub.totalSends(ids)).as("every user reached the provider exactly once")
                .isEqualTo(users.size());
        assertThat(jdbc.queryForObject("SELECT shard_done FROM reach_execution WHERE id = ?", Integer.class,
                executionId)).as("shard counted once").isEqualTo(1);
    }

    @Test
    void pauseSuspendsShardsAndResumeSendsTheRestOnce() throws Exception {
        List<Long> users = users(1_200);
        String taskId = task("APP_PUSH", template("APP_PUSH", "t", "c", null),
                RemoteStub.staticAudience(users), Map.of());
        schedule(taskId);
        RemoteStub.sendLatency(15);
        scheduler.runOnce();
        Thread.sleep(1500);
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/pause", null)
                .<String>read("$.data.status")).isEqualTo("PAUSED");
        quiesce(taskId);
        assertThat(count(taskId, "SENT") + count(taskId, "FAILED")).as("paused part way").isLessThan(users.size());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reach_shard s JOIN reach_execution e ON e.id = "
                + "s.execution_id WHERE e.task_id = ? AND s.status = 'SUSPENDED'", Integer.class,
                Long.parseLong(taskId))).isPositive();
        scheduler.runOnce();
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId, null)
                .<String>read("$.data.status")).as("no completion while paused").isEqualTo("PAUSED");

        RemoteStub.sendLatency(0);
        api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/resume", null);
        scheduler.runOnce();
        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(500))
                .until(() -> count(taskId, "SENT") + count(taskId, "FAILED") == users.size());
        List<Long> ids = jdbc.queryForList("SELECT id FROM reach_message WHERE task_id = ?", Long.class,
                Long.parseLong(taskId));
        assertThat(ids).hasSize(users.size()).allSatisfy(id -> assertThat(RemoteStub.sends(id)).isEqualTo(1));
        scheduler.runOnce();
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + taskId, null)
                .<String>read("$.data.status")).isEqualTo("COMPLETED");
    }

    @Test
    void cancelSkipsWhatWasNotSent() throws Exception {
        List<Long> users = users(1_200);
        long audienceId = RemoteStub.staticAudience(users);
        String taskId = task("APP_PUSH", template("APP_PUSH", "t", "c", null), audienceId, Map.of());
        schedule(taskId);
        RemoteStub.sendLatency(15);
        scheduler.runOnce();
        Thread.sleep(1500);
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/cancel", null)
                .<String>read("$.data.status")).isEqualTo("CANCELLED");
        quiesce(taskId);
        long sent = count(taskId, "SENT") + count(taskId, "FAILED");
        assertThat(sent).isLessThan(users.size());
        assertThat(count(taskId, "PENDING")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM reach_execution WHERE task_id = ?", String.class,
                Long.parseLong(taskId))).isEqualTo("CANCELLED");
        assertThat(RemoteStub.released(audienceId, Long.parseLong(taskId))).isTrue();
        long skipped = jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? AND "
                + "skip_reason = 'TASK_CANCELLED'", Long.class, Long.parseLong(taskId));
        assertThat(sent + skipped).as("created messages are sent or skipped, never left open")
                .isEqualTo(jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? AND "
                        + "(skip_reason IS NULL OR skip_reason <> 'NO_CONTACT')", Long.class,
                        Long.parseLong(taskId)));
    }

    @Test
    void dynamicAudienceWaitsForItsSnapshot() {
        List<Long> users = users(50);
        long audienceId = RemoteStub.dynamicAudience(users, 2);
        String taskId = task("IN_APP", template("IN_APP", "t", "c", null), audienceId, Map.of());
        assertThat(schedule(taskId).<Integer>read("$.data.audienceVersion")).isEqualTo(3);
        scheduler.runOnce();
        scheduler.runOnce();
        assertThat(jdbc.queryForObject("SELECT status FROM reach_execution WHERE task_id = ?", String.class,
                Long.parseLong(taskId))).as("snapshot still PENDING").isEqualTo("PREPARING");
        scheduler.runOnce();
        await().atMost(Duration.ofSeconds(30)).until(() -> count(taskId, "DELIVERED") == users.size());
    }

    @Test
    void taskValidationAndStateRules() {
        List<Long> users = users(5);
        long audienceId = RemoteStub.staticAudience(users);
        String push = template("APP_PUSH", "t", "c", null);
        Map<String, Object> body = taskBody("SMS", push, audienceId, Map.of());
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", body).code()).isEqualTo(30014);

        Map<String, Object> early = taskBody("APP_PUSH", push, audienceId, Map.of());
        early.put("sendNow", false);
        early.put("scheduleAt", Instant.now().plusSeconds(20).toString());
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", early).code()).isEqualTo(30012);

        Map<String, Object> goal = taskBody("APP_PUSH", push, audienceId, Map.of());
        goal.put("conversionGoal", Map.of("type", "CAMPAIGN_PARTICIPATION", "campaignId", "123"));
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", goal).code()).isEqualTo(30015);
        goal.put("conversionGoal", Map.of("type", "CAMPAIGN_PARTICIPATION",
                "campaignId", Long.toString(RemoteStub.campaign())));
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", goal).code()).isZero();

        Map<String, Object> event = taskBody("APP_PUSH", push, audienceId, Map.of());
        event.put("taskType", "EVENT");
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", event).code()).isEqualTo(30013);

        Map<String, Object> missingAudience = taskBody("APP_PUSH", push, RemoteStub.newId(), Map.of());
        String orphan = api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", missingAudience).read("$.data.id");
        assertThat(schedule(orphan).code()).as("audience-service rejects the audience").isEqualTo(30016);

        String taskId = task("APP_PUSH", push, audienceId, Map.of());
        schedule(taskId);
        assertThat(schedule(taskId).code()).isEqualTo(30011);
        assertThat(api.operator(HttpMethod.DELETE, "/api/v1/admin/reach-tasks/" + taskId, null).code())
                .isEqualTo(30011);
        Response template = api.operator(HttpMethod.GET, "/api/v1/admin/templates/" + push, null);
        assertThat(api.operator(HttpMethod.PUT, "/api/v1/admin/templates/" + push, Map.of("version",
                template.<Integer>read("$.data.version"), "name", "x", "title", "t", "content", "changed")).code())
                .as("used by a scheduled task").isEqualTo(30004);
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/pause", null)
                .<String>read("$.data.status")).as("P1: a scheduled task can pause").isEqualTo("PAUSED");
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/resume", null)
                .<String>read("$.data.status")).as("back to SCHEDULED: it never started").isEqualTo("SCHEDULED");
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/activate", null).code())
                .as("only event tasks activate").isEqualTo(30011);
    }

    // ------------------------------------------------------------------ helpers

    private static List<Long> users(int count) {
        long base = RemoteStub.newId();
        return LongStream.range(base, base + count).boxed().toList();
    }

    private String template(String channel, String title, String content, String link) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "tpl-" + ThreadLocalRandom.current().nextInt(1_000_000));
        body.put("channel", channel);
        body.put("title", title);
        body.put("content", content);
        body.put("link", link);
        Response created = api.operator(HttpMethod.POST, "/api/v1/admin/templates", body);
        assertThat(created.code()).as(created.toString()).isZero();
        return created.read("$.data.id");
    }

    private Map<String, Object> taskBody(String channel, String templateId, long audienceId, Map<String, String> params) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "task-" + ThreadLocalRandom.current().nextInt(1_000_000));
        body.put("taskType", "SCHEDULED");
        body.put("channel", channel);
        body.put("templateId", templateId);
        body.put("params", params);
        body.put("audienceId", Long.toString(audienceId));
        body.put("sendNow", true);
        return body;
    }

    private String task(String channel, String templateId, long audienceId, Map<String, String> params) {
        Response created = api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks",
                taskBody(channel, templateId, audienceId, params));
        assertThat(created.code()).as(created.toString()).isZero();
        return created.read("$.data.id");
    }

    private Response schedule(String taskId) {
        return api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/schedule", null);
    }

    private long count(String taskId, String status) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? AND status = ?", Long.class,
                Long.parseLong(taskId), status);
    }

    private String status(long messageId) {
        return jdbc.queryForObject("SELECT status FROM reach_message WHERE id = ?", String.class, messageId);
    }

    private long messageOf(String taskId, long userId) {
        return jdbc.queryForObject("SELECT id FROM reach_message WHERE task_id = ? AND user_id = ?", Long.class,
                Long.parseLong(taskId), userId);
    }

    private String statusOf(String taskId, long userId) {
        return status(messageOf(taskId, userId));
    }

    private String skipReasonOf(String taskId, long userId) {
        return jdbc.queryForObject("SELECT skip_reason FROM reach_message WHERE id = ?", String.class,
                messageOf(taskId, userId));
    }

    private int searchCount(String path) {
        int total = 0;
        String cursor = null;
        do {
            Response page = api.operator(HttpMethod.GET, path + (cursor == null ? "" : "&cursor=" + cursor), null);
            if (page.code() != 0) {
                return -1;
            }
            total += page.<List<?>>read("$.data.items").size();
            cursor = page.read("$.data.nextCursor");
        } while (cursor != null);
        return total;
    }

    /** Waits until no message of the task changes for 3 seconds. */
    private void quiesce(String taskId) throws InterruptedException {
        String previous = null;
        for (int i = 0; i < 60; i++) {
            String current = jdbc.queryForObject("SELECT CONCAT(COUNT(*), ':', COALESCE(SUM(status_rank), 0)) "
                    + "FROM reach_message WHERE task_id = ?", String.class, Long.parseLong(taskId));
            if (current.equals(previous)) {
                return;
            }
            previous = current;
            Thread.sleep(3000);
        }
        throw new AssertionError("task " + taskId + " never settled");
    }

    private void receipt(long messageId, String type) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messageId", Long.toString(messageId));
        payload.put("type", type);
        payload.put("occurredAt", Instant.now().toString());
        if ("DELIVERY_FAILED".equals(type)) {
            payload.put("failReason", "handset unreachable");
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(ThreadLocalRandom.current().nextLong(1L << 50, 1L << 62)));
        envelope.put("eventType", type);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("source", "test");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        rocketMQTemplate.getProducer().send(new Message(MqTopics.REACH_RECEIPT, type, messageId + ":" + type,
                objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
    }
}
