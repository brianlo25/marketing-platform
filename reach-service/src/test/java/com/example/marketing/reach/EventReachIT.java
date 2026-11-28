package com.example.marketing.reach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.application.RetryService;
import com.example.marketing.reach.application.TaskScheduler;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.port.FrequencyLimiter;
import com.example.marketing.reach.domain.port.ReachRecordSummary;
import com.example.marketing.reach.domain.setting.FrequencyCap;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.infrastructure.redis.RedisKeys;
import com.example.marketing.reach.support.Api;
import com.example.marketing.reach.support.Api.Response;
import com.example.marketing.reach.support.IntegrationTestBase;
import com.example.marketing.reach.support.ReachSettings;
import com.example.marketing.reach.support.RemoteStub;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.LongStream;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Advanced reach end to end (PRD RCH-012～021, RCH-028, 6.12～6.17; M5): frequency caps (also concurrent),
 * subscriptions, quiet-hour deferral and skipping, cart-abandoned and coupon-expiring triggers with audience
 * filter, cooldown and redelivery, last-click conversions, the outcome summary (ES aggregation against MySQL)
 * and the offline-campaign pause.
 */
class EventReachIT extends IntegrationTestBase {

    private static final Duration WAIT = Duration.ofMinutes(2);

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TaskScheduler scheduler;
    @Autowired
    private RetryService retries;
    @Autowired
    private com.example.marketing.reach.application.DispatchService dispatch;
    @Autowired
    private FrequencyLimiter frequency;
    @Autowired
    private MessageRepository messages;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private ObjectMapper objectMapper;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(rest);
        ReachSettings.quietHoursOff(api);
    }

    @AfterEach
    void restoreDefaults() {
        ReachSettings.frequencyCap(api, 3, 2, 1, 1, 5);
        ReachSettings.quietHoursOff(api);
    }

    @Test
    void concurrentSendsNeverExceedTheDailyCaps() throws Exception {
        long userId = RemoteStub.newId();
        LocalDate day = BusinessClock.bizDate(Instant.now());
        Map<Channel, Integer> channels = new EnumMap<>(Channel.class);
        channels.put(Channel.APP_PUSH, 2);
        channels.put(Channel.SMS, 2);
        channels.put(Channel.EMAIL, 2);
        channels.put(Channel.IN_APP, 5);
        FrequencyCap cap = new FrequencyCap(3, channels);

        assertThat(acquireConcurrently(userId, Channel.APP_PUSH, day, cap, 50)).as("channel cap").isEqualTo(2);
        assertThat(acquireConcurrently(userId, Channel.SMS, day, cap, 50)).as("global cap 3 = 2 + 1").isEqualTo(1);
        assertThat(acquireConcurrently(userId, Channel.EMAIL, day, cap, 50)).isZero();
        assertThat(acquireConcurrently(userId, Channel.IN_APP, day, cap, 50)).as("in-app has its own cap")
                .isEqualTo(5);
        assertThat(frequency.acquire(userId, Channel.EMAIL, day, cap)).isEqualTo(FrequencyLimiter.Result.GLOBAL_CAPPED);

        // a final failure gives the count back
        frequency.release(userId, Channel.SMS, day);
        assertThat(frequency.acquire(userId, Channel.EMAIL, day, cap)).isEqualTo(FrequencyLimiter.Result.OK);
        assertThat(redis.getExpire(RedisKeys.frequency(userId, day.format(DateTimeFormatter.BASIC_ISO_DATE))))
                .as("keys carry a TTL").isPositive();
        Response audit = api.admin(HttpMethod.GET, "/api/v1/admin/frequency/users/" + userId, "ADMIN", null);
        assertThat(audit.<Map<String, Object>>read("$.data.counts")).containsEntry("IN_APP", 5);
    }

    @Test
    void theBatchedCheckOfAShardMatchesOneByOneChecks() {
        // one pipelined round trip per shard (DispatchService): each user is still checked and counted atomically
        LocalDate day = BusinessClock.bizDate(Instant.now());
        Map<Channel, Integer> channels = new EnumMap<>(Channel.class);
        channels.put(Channel.APP_PUSH, 1);
        channels.put(Channel.SMS, 1);
        channels.put(Channel.EMAIL, 1);
        channels.put(Channel.IN_APP, 2);
        FrequencyCap cap = new FrequencyCap(3, channels);
        List<Long> shard = users(5);
        long full = shard.get(2);
        frequency.acquire(full, Channel.IN_APP, day, cap);
        frequency.acquire(full, Channel.IN_APP, day, cap);

        Map<Long, FrequencyLimiter.Result> results = frequency.acquireAll(shard, Channel.IN_APP, day, cap);
        assertThat(results).hasSize(5).containsEntry(full, FrequencyLimiter.Result.CHANNEL_CAPPED);
        assertThat(results.values().stream().filter(r -> r == FrequencyLimiter.Result.OK)).hasSize(4);
        assertThat(frequency.counts(shard.get(0), day)).containsEntry("IN_APP", 1).containsEntry("TOTAL", 0);
        assertThat(frequency.counts(full, day)).as("a capped user is not counted").containsEntry("IN_APP", 2);
        assertThat(frequency.acquireAll(shard, Channel.IN_APP, day, cap).get(shard.get(0)))
                .isEqualTo(FrequencyLimiter.Result.OK);
        assertThat(frequency.acquireAll(shard, Channel.IN_APP, day, cap).get(shard.get(0)))
                .as("the third in-app message of the day").isEqualTo(FrequencyLimiter.Result.CHANNEL_CAPPED);
        assertThat(frequency.acquireAll(List.of(), Channel.IN_APP, day, cap)).isEmpty();
    }

    @Test
    void aMessageIsCountedOnceHoweverOftenItIsRetried() {
        // markers (the dedup keys): a redelivered shard or a retried send whose reply was lost counts nothing twice
        LocalDate day = BusinessClock.bizDate(Instant.now());
        Map<Channel, Integer> channels = new EnumMap<>(Channel.class);
        channels.put(Channel.APP_PUSH, 2);
        channels.put(Channel.SMS, 1);
        channels.put(Channel.EMAIL, 1);
        channels.put(Channel.IN_APP, 5);
        FrequencyCap cap = new FrequencyCap(3, channels);
        long user = RemoteStub.newId();
        assertThat(frequency.acquire(user, Channel.APP_PUSH, day, cap, "T:1")).isEqualTo(FrequencyLimiter.Result.OK);
        assertThat(frequency.acquire(user, Channel.APP_PUSH, day, cap, "T:1")).isEqualTo(FrequencyLimiter.Result.OK);
        assertThat(frequency.counts(user, day)).containsEntry("APP_PUSH", 1).containsEntry("TOTAL", 1)
                .as("markers are not counts").doesNotContainKey("m:T:1");
        assertThat(frequency.acquire(user, Channel.APP_PUSH, day, cap, "T:2")).isEqualTo(FrequencyLimiter.Result.OK);
        assertThat(frequency.acquire(user, Channel.APP_PUSH, day, cap, "T:3"))
                .isEqualTo(FrequencyLimiter.Result.CHANNEL_CAPPED);
        assertThat(frequency.acquire(user, Channel.APP_PUSH, day, cap, "T:2")).as("already counted")
                .isEqualTo(FrequencyLimiter.Result.OK);

        frequency.release(user, Channel.APP_PUSH, day, "T:2");
        frequency.release(user, Channel.APP_PUSH, day, "T:2");
        frequency.release(user, Channel.APP_PUSH, day, "T:3");
        assertThat(frequency.counts(user, day)).as("released once; T:3 was never counted")
                .containsEntry("APP_PUSH", 1).containsEntry("TOTAL", 1);

        List<Long> shard = users(250);
        Map<Long, String> markers = new LinkedHashMap<>();
        shard.forEach(u -> markers.put(u, "B:7:" + u));
        assertThat(frequency.acquireAll(markers, Channel.IN_APP, day, cap).values())
                .containsOnly(FrequencyLimiter.Result.OK);
        assertThat(frequency.acquireAll(markers, Channel.IN_APP, day, cap).values()).as("the shard redelivered")
                .containsOnly(FrequencyLimiter.Result.OK);
        assertThat(frequency.counts(shard.get(249), day)).as("250 users in three pipelines, counted once")
                .containsEntry("IN_APP", 1);
    }

    @Test
    void scheduledTasksRespectFrequencyCapsAndSubscriptions() {
        ReachSettings.frequencyCap(api, 3, 2, 1, 1, 2);
        List<Long> users = users(20);
        long unsubscribed = users.get(0);
        assertThat(api.app(HttpMethod.PUT, "/api/v1/app/reach/subscriptions/IN_APP", unsubscribed,
                Map.of("subscribed", false)).code()).isZero();
        assertThat(api.app(HttpMethod.GET, "/api/v1/app/reach/subscriptions", unsubscribed)
                .<Boolean>read("$.data.IN_APP")).isFalse();
        long audienceId = RemoteStub.staticAudience(users);
        String template = template("IN_APP", "{{campaignName}}", "Hi {{nickname}}", null);

        List<String> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String taskId = create(scheduledBody("IN_APP", template, audienceId, null));
            assertThat(action(taskId, "schedule").<String>read("$.data.status")).isEqualTo("SCHEDULED");
            scheduler.runOnce();
            await().atMost(WAIT).until(() -> count(taskId, null) == users.size());
            tasks.add(taskId);
        }
        for (String taskId : tasks.subList(0, 2)) {
            assertThat(count(taskId, "DELIVERED")).isEqualTo(users.size() - 1);
            assertThat(skipReasonOf(taskId, unsubscribed)).isEqualTo("UNSUBSCRIBED");
        }
        String third = tasks.get(2);
        assertThat(count(third, "DELIVERED")).as("in-app cap 2 reached").isZero();
        assertThat(skipReasonOf(third, users.get(5))).isEqualTo("FREQ_CAPPED");
        assertThat(skipReasonOf(third, unsubscribed)).isEqualTo("UNSUBSCRIBED");
        Response audit = api.admin(HttpMethod.GET, "/api/v1/admin/frequency/users/" + users.get(5), "ADMIN", null);
        assertThat(audit.<Map<String, Object>>read("$.data.counts")).containsEntry("IN_APP", 2);

        // a redelivered shard (lost ack) creates and counts nothing twice
        long first = Long.parseLong(tasks.get(0));
        long executionId = jdbc.queryForObject("SELECT id FROM reach_execution WHERE task_id = ?", Long.class, first);
        jdbc.update("UPDATE reach_shard SET status = 'PENDING' WHERE execution_id = ?", executionId);
        dispatch.process(first, executionId, 1, users);
        assertThat(count(tasks.get(0), null)).isEqualTo(users.size());
        assertThat(api.admin(HttpMethod.GET, "/api/v1/admin/frequency/users/" + users.get(5), "ADMIN", null)
                .<Map<String, Object>>read("$.data.counts")).containsEntry("IN_APP", 2);
    }

    @Test
    void quietHoursDeferOrSkipAndDeferredMessagesGoOutAfterwards() throws Exception {
        LocalTime local = LocalTime.now(BusinessClock.ZONE).truncatedTo(ChronoUnit.MINUTES);
        ReachSettings.quietHours(api, local.minusHours(1).toString(), local.plusHours(1).toString(),
                List.of("APP_PUSH"), 0);
        List<Long> users = users(5);
        long audienceId = RemoteStub.staticAudience(users);
        String template = template("APP_PUSH", "晚安", "Hi {{nickname}}", null);

        String deferTask = create(scheduledBody("APP_PUSH", template, audienceId, null));
        action(deferTask, "schedule");
        Map<String, Object> skipBody = scheduledBody("APP_PUSH", template, audienceId, null);
        skipBody.put("quietPolicy", "SKIP");
        String skipTask = create(skipBody);
        action(skipTask, "schedule");
        scheduler.runOnce();
        await().atMost(WAIT).until(() -> count(deferTask, "DEFERRED") == users.size()
                && count(skipTask, "SKIPPED") == users.size());
        assertThat(skipReasonOf(skipTask, users.get(0))).isEqualTo("QUIET_HOURS");
        Instant until = jdbc.queryForObject("SELECT MIN(deferred_until) FROM reach_message WHERE task_id = ?",
                java.sql.Timestamp.class, Long.parseLong(deferTask)).toInstant();
        assertThat(until).as("the end of the window (no jitter)").isAfter(Instant.now().plus(Duration.ofMinutes(55)));
        assertThat(redis.keys("mkt:reach:freq:" + users.get(0) + ":*")).as("deferral counts nothing yet")
                .isEmpty();

        // the window is over (and the timer was lost): the compensation job sends them
        ReachSettings.quietHoursOff(api);
        jdbc.update("UPDATE reach_message SET deferred_until = ? WHERE task_id = ?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofMinutes(10))), Long.parseLong(deferTask));
        assertThat(retries.compensateDeferred()).isEqualTo(users.size());
        await().atMost(WAIT).until(() -> jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? "
                + "AND sent_at IS NOT NULL", Long.class, Long.parseLong(deferTask)) == users.size());
        assertThat(count(deferTask, "DEFERRED")).isZero();
    }

    @Test
    void cartRemindersFollowPaymentsAudienceCooldownAndRedelivery() throws Exception {
        long buyer = RemoteStub.newId();
        long paid = RemoteStub.newId();
        long outsider = RemoteStub.newId();
        long audienceId = RemoteStub.staticAudience(List.of(buyer, paid));
        String template = template("IN_APP", "購物車提醒", "{{nickname}}，你的 {{skuId}} 還在購物車", null);
        Map<String, Object> body = eventBody("IN_APP", template, Map.of("type", "CART_ABANDONED", "delayMinutes", 10));
        body.put("audienceId", Long.toString(audienceId));
        String taskId = create(body);
        assertThat(action(taskId, "activate").<String>read("$.data.status")).isEqualTo("ACTIVE");

        Instant cartAt = Instant.now().minus(Duration.ofMinutes(11)).truncatedTo(ChronoUnit.MILLIS);
        userEvent("ORDER_PAID", Map.of("userId", Long.toString(paid), "orderId", Long.toString(RemoteStub.newId()),
                "amount", 100, "paidAt", Instant.now().minus(Duration.ofMinutes(5)).toString()), Instant.now());
        await().atMost(WAIT).until(() -> Boolean.TRUE.equals(redis.hasKey(RedisKeys.lastPaid(paid))));
        for (long user : List.of(buyer, paid, outsider)) {
            userEvent("CART_ADD", Map.of("userId", Long.toString(user), "skuId", "SKU-42"), cartAt);
        }
        await().atMost(WAIT).until(() -> rows(taskId, buyer) == 1 && rows(taskId, outsider) == 1
                && "DELIVERED".equals(statusOf(taskId, buyer)));
        assertThat(jdbc.queryForObject("SELECT content FROM reach_message WHERE task_id = ? AND user_id = ?",
                String.class, Long.parseLong(taskId), buyer)).isEqualTo("用戶" + (buyer % 1000) + "，你的 SKU-42 還在購物車");
        assertThat(skipReasonOf(taskId, outsider)).isEqualTo("AUDIENCE_MISMATCH");

        // another cart within the cooldown is a duplicate; the same cart again (redelivered) changes nothing
        userEvent("CART_ADD", Map.of("userId", Long.toString(buyer), "skuId", "SKU-7"),
                cartAt.minus(Duration.ofMinutes(2)));
        await().atMost(WAIT).until(() -> rows(taskId, buyer) == 2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? AND user_id = ? "
                + "AND skip_reason = 'DUPLICATE'", Long.class, Long.parseLong(taskId), buyer)).isEqualTo(1);
        userEvent("CART_ADD", Map.of("userId", Long.toString(buyer), "skuId", "SKU-42"), cartAt);
        await().atMost(WAIT).until(() -> !Boolean.TRUE.equals(redis.hasKey(RedisKeys.cartPending(
                Long.parseLong(taskId), buyer))));
        Thread.sleep(3000);
        assertThat(rows(taskId, buyer)).as("the redelivered cart: same dedup key").isEqualTo(2);
        assertThat(rows(taskId, paid)).as("paid after adding to the cart").isZero();

        assertThat(action(taskId, "end").<String>read("$.data.status")).isEqualTo("ENDED");
        assertThat(RemoteStub.released(audienceId, Long.parseLong(taskId))).isTrue();
    }

    @Test
    void couponRemindersAreSentOncePerCouponOfTheirCampaign() throws Exception {
        long campaignId = RemoteStub.campaign();
        long otherCampaign = RemoteStub.campaign();
        String template = template("IN_APP", "券即將到期", "{{couponName}} 將於 {{expireAt}} 到期", null);
        String taskId = create(eventBody("IN_APP", template, Map.of("type", "COUPON_EXPIRING",
                "campaignId", Long.toString(campaignId))));
        action(taskId, "activate");

        long user = RemoteStub.newId();
        long coupon = RemoteStub.newId();
        Instant expireAt = Instant.parse("2026-12-01T15:59:00Z");
        couponExpiring(coupon, user, campaignId, expireAt);
        couponExpiring(coupon, user, campaignId, expireAt);
        couponExpiring(RemoteStub.newId(), user, otherCampaign, expireAt);
        await().atMost(WAIT).until(() -> rows(taskId, user) == 1 && "DELIVERED".equals(statusOf(taskId, user)));
        Thread.sleep(3000);
        assertThat(rows(taskId, user)).as("concurrent copies of one event: one message").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT content FROM reach_message WHERE task_id = ? AND user_id = ?",
                String.class, Long.parseLong(taskId), user)).isEqualTo("滿千折百 將於 2026-12-01 23:59 到期");
    }

    @Test
    void clicksConvertOncePerEventAndTheSummaryMatchesMySql() throws Exception {
        long campaignId = RemoteStub.campaign();
        List<Long> users = users(3);
        long clicker = users.get(0);
        long idle = users.get(1);
        long audienceId = RemoteStub.staticAudience(users);
        String template = template("IN_APP", "雙 11", "Hi {{nickname}}", "app://campaign/1");
        String orderTask = create(scheduledBody("IN_APP", template, audienceId, Map.of("type", "ORDER_PAID")));
        String joinTask = create(scheduledBody("IN_APP", template, audienceId,
                Map.of("type", "CAMPAIGN_PARTICIPATION", "campaignId", Long.toString(campaignId))));
        action(orderTask, "schedule");
        action(joinTask, "schedule");
        scheduler.runOnce();
        await().atMost(WAIT).until(() -> count(orderTask, "DELIVERED") == 3 && count(joinTask, "DELIVERED") == 3);
        long orderMessage = messageOf(orderTask, clicker);
        long joinMessage = messageOf(joinTask, clicker);
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/reach/messages/" + orderMessage + "/click", clicker).code())
                .isZero();
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/reach/messages/" + joinMessage + "/click", clicker).code())
                .isZero();
        // the click is stored before the API returns: the participation right after it can be attributed
        assertThat(jdbc.queryForObject("SELECT status FROM reach_message WHERE id = ?", String.class, joinMessage))
                .isEqualTo("CLICKED");
        long participationId = RemoteStub.newId();
        participation(participationId, clicker, campaignId);
        await().atMost(WAIT).until(() -> conversions(joinTask) == 1);

        long orderId = RemoteStub.newId();
        for (int i = 0; i < 2; i++) {
            userEvent("ORDER_PAID", Map.of("userId", Long.toString(clicker), "orderId", Long.toString(orderId),
                    "amount", "199.00", "paidAt", Instant.now().toString()), Instant.now());
            participation(participationId, clicker, campaignId);
        }
        userEvent("ORDER_PAID", Map.of("userId", Long.toString(idle), "orderId", Long.toString(RemoteStub.newId()),
                "amount", "50", "paidAt", Instant.now().toString()), Instant.now());
        await().atMost(WAIT).until(() -> conversions(orderTask) == 1 && conversions(joinTask) == 1);
        Thread.sleep(3000);
        assertThat(conversions(orderTask)).as("uk_type_ref: one order counts once").isEqualTo(1);
        assertThat(conversions(joinTask)).as("a redelivered participation counts once").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT converted FROM reach_message WHERE id = ?", Boolean.class,
                orderMessage)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reach_conversion WHERE user_id = ?", Long.class, idle))
                .as("no click, no conversion").isZero();

        await().atMost(WAIT).until(() -> "1".equals(api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/"
                + orderTask + "/report", null).read("$.data.conversions")));
        Response report = api.operator(HttpMethod.GET, "/api/v1/admin/reach-tasks/" + orderTask + "/report", null);
        assertThat(decimal(report.read("$.data.conversionAmount"))).isEqualByComparingTo("199.00");

        // ES aggregation once the read model caught up; it agrees with the MySQL fallback
        String path = "/api/v1/admin/reach-records/summary?taskId=" + orderTask;
        await().atMost(WAIT).pollInterval(Duration.ofSeconds(1)).until(() -> {
            Response summary = api.operator(HttpMethod.GET, path, null);
            return summary.code() == 0 && !summary.<List<?>>read("$.data").isEmpty()
                    && "1".equals(summary.read("$.data[0].converted"))
                    && "1".equals(summary.read("$.data[0].clicked"));
        });
        Response byChannel = api.operator(HttpMethod.GET, path, null);
        ReachRecordSummary.Row mysql = messages.summary(Long.parseLong(orderTask), null,
                ReachRecordSummary.GroupBy.CHANNEL).get(0);
        assertThat(byChannel.<String>read("$.data[0].key")).isEqualTo("IN_APP").isEqualTo(mysql.key());
        assertThat(byChannel.<String>read("$.data[0].messages")).isEqualTo(Long.toString(mysql.messages()));
        assertThat(byChannel.<String>read("$.data[0].delivered")).isEqualTo(Long.toString(mysql.delivered()));
        assertThat(decimal(byChannel.read("$.data[0].rates.deliveryRate"))).isEqualByComparingTo("1");
        assertThat(decimal(byChannel.read("$.data[0].rates.ctr"))).as("1 click / 3 delivered")
                .isEqualByComparingTo(mysql.rates().ctr()).isEqualByComparingTo("0.3333");
        assertThat(decimal(byChannel.read("$.data[0].conversionAmount")))
                .isEqualByComparingTo(mysql.conversionAmount()).isEqualByComparingTo("199.00");
        Response byDay = api.operator(HttpMethod.GET, path + "&groupBy=DAY", null);
        String today = BusinessClock.bizDate(Instant.now()).toString();
        assertThat(byDay.<String>read("$.data[0].key")).isEqualTo(today).isEqualTo(messages.summary(
                Long.parseLong(orderTask), null, ReachRecordSummary.GroupBy.DAY).get(0).key());
        assertThat(api.operator(HttpMethod.GET, path + "&from=" + LocalDate.parse(today).plusDays(1), null)
                .<List<?>>read("$.data")).as("outside the date range").isEmpty();
    }

    @Test
    void anOfflineCampaignPausesTheTasksAimingAtIt() throws Exception {
        long campaignId = RemoteStub.campaign();
        long audienceId = RemoteStub.staticAudience(users(3));
        String template = template("IN_APP", "活動", "Hi {{nickname}}", null);
        Map<String, Object> body = scheduledBody("IN_APP", template, audienceId,
                Map.of("type", "CAMPAIGN_PARTICIPATION", "campaignId", Long.toString(campaignId)));
        body.put("sendNow", false);
        body.put("scheduleAt", Instant.now().plus(Duration.ofHours(2)).toString());
        String taskId = create(body);
        assertThat(action(taskId, "schedule").<String>read("$.data.status")).isEqualTo("SCHEDULED");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("campaignId", Long.toString(campaignId));
        payload.put("fromStatus", "RUNNING");
        payload.put("toStatus", "OFFLINE");
        payload.put("action", "OFFLINE");
        payload.put("changedAt", Instant.now().toString());
        send(MqTopics.CAMPAIGN_STATUS_CHANGED, "OFFLINE", "CAMPAIGN_STATUS_CHANGED", payload, Instant.now());
        await().atMost(WAIT).until(() -> "PAUSED".equals(taskStatus(taskId)));
        assertThat(action(taskId, "resume").<String>read("$.data.status")).isEqualTo("SCHEDULED");
    }

    // ------------------------------------------------------------------ helpers

    private int acquireConcurrently(long userId, Channel channel, LocalDate day, FrequencyCap cap, int threads)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<FrequencyLimiter.Result>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return frequency.acquire(userId, channel, day, cap);
                }));
            }
            start.countDown();
            int ok = 0;
            for (Future<FrequencyLimiter.Result> result : results) {
                if (result.get() == FrequencyLimiter.Result.OK) {
                    ok++;
                }
            }
            return ok;
        } finally {
            pool.shutdownNow();
        }
    }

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

    private Map<String, Object> scheduledBody(String channel, String templateId, long audienceId,
                                              Map<String, String> goal) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "task-" + ThreadLocalRandom.current().nextInt(1_000_000));
        body.put("taskType", "SCHEDULED");
        body.put("channel", channel);
        body.put("templateId", templateId);
        body.put("params", Map.of("campaignName", "雙 11"));
        body.put("audienceId", Long.toString(audienceId));
        body.put("sendNow", true);
        if (goal != null) {
            body.put("conversionGoal", goal);
        }
        return body;
    }

    private Map<String, Object> eventBody(String channel, String templateId, Map<String, Object> trigger) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "event-" + ThreadLocalRandom.current().nextInt(1_000_000));
        body.put("taskType", "EVENT");
        body.put("channel", channel);
        body.put("templateId", templateId);
        body.put("trigger", trigger);
        return body;
    }

    private String create(Map<String, Object> body) {
        Response created = api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks", body);
        assertThat(created.code()).as(created.toString()).isZero();
        return created.read("$.data.id");
    }

    private Response action(String taskId, String action) {
        Response response = api.operator(HttpMethod.POST, "/api/v1/admin/reach-tasks/" + taskId + "/" + action,
                null);
        assertThat(response.code()).as(response.toString()).isZero();
        return response;
    }

    private String taskStatus(String taskId) {
        return jdbc.queryForObject("SELECT status FROM reach_task WHERE id = ?", String.class, Long.parseLong(taskId));
    }

    private long count(String taskId, String status) {
        return status == null
                ? jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ?", Long.class,
                Long.parseLong(taskId))
                : jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? AND status = ?",
                Long.class, Long.parseLong(taskId), status);
    }

    private long rows(String taskId, long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reach_message WHERE task_id = ? AND user_id = ?",
                Long.class, Long.parseLong(taskId), userId);
    }

    private long conversions(String taskId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reach_conversion WHERE task_id = ?", Long.class,
                Long.parseLong(taskId));
    }

    private long messageOf(String taskId, long userId) {
        return jdbc.queryForObject("SELECT id FROM reach_message WHERE task_id = ? AND user_id = ? LIMIT 1",
                Long.class, Long.parseLong(taskId), userId);
    }

    private String statusOf(String taskId, long userId) {
        return jdbc.queryForObject("SELECT status FROM reach_message WHERE id = ?", String.class,
                messageOf(taskId, userId));
    }

    private String skipReasonOf(String taskId, long userId) {
        return jdbc.queryForObject("SELECT skip_reason FROM reach_message WHERE id = ?", String.class,
                messageOf(taskId, userId));
    }

    private static BigDecimal decimal(Object value) {
        return new BigDecimal(String.valueOf(value));
    }

    private void userEvent(String type, Map<String, Object> payload, Instant occurredAt) throws Exception {
        send(MqTopics.USER_EVENT, type, type, payload, occurredAt);
    }

    private void couponExpiring(long userCouponId, long userId, long campaignId, Instant expireAt) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userCouponId", Long.toString(userCouponId));
        payload.put("userId", Long.toString(userId));
        payload.put("campaignId", Long.toString(campaignId));
        payload.put("couponName", "滿千折百");
        payload.put("couponType", "AMOUNT_OFF");
        payload.put("expireAt", expireAt.toString());
        send(MqTopics.COUPON_EXPIRING, "COUPON_EXPIRING", "COUPON_EXPIRING", payload, Instant.now());
    }

    private void participation(long participationId, long userId, long campaignId) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("participationId", Long.toString(participationId));
        payload.put("campaignId", Long.toString(campaignId));
        payload.put("userId", Long.toString(userId));
        payload.put("playType", "COUPON");
        payload.put("participatedAt", Instant.now().toString());
        send(MqTopics.CAMPAIGN_PARTICIPATED, "WIN", "CAMPAIGN_PARTICIPATED", payload, Instant.now());
    }

    private void send(String topic, String tag, String eventType, Map<String, Object> payload, Instant occurredAt)
            throws Exception {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(ThreadLocalRandom.current().nextLong(1L << 50, 1L << 62)));
        envelope.put("eventType", eventType);
        envelope.put("occurredAt", occurredAt.toString());
        envelope.put("source", "test");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        rocketMQTemplate.getProducer().send(new Message(topic, tag, Long.toString(RemoteStub.newId()),
                objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
    }
}
