package com.example.marketing.reach;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.reach.support.Api;
import com.example.marketing.reach.support.Api.Response;
import com.example.marketing.reach.support.IntegrationTestBase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;

/**
 * Template API (PRD RCH-001, RCH-002) and channel rate-limit settings (RCH-008).
 */
class TemplateSettingApiIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void templatesValidateVariablesAndChannelLimitsAndPreview() {
        Api api = new Api(rest);
        assertThat(create(api, "APP_PUSH", "Hi {{nick name}}", "c", null).code()).as("invalid name")
                .isEqualTo(30002);
        assertThat(create(api, "APP_PUSH", "Hi {{nickname", "c", null).code()).as("unclosed").isEqualTo(30002);
        assertThat(create(api, "SMS", null, "x".repeat(71), null).code()).as("SMS 70 characters").isEqualTo(30003);
        assertThat(create(api, "SMS", "title", "c", null).code()).as("SMS has no title").isEqualTo(30005);
        assertThat(create(api, "EMAIL", null, "<p>c</p>", null).code()).as("EMAIL needs a subject")
                .isEqualTo(30005);
        assertThat(create(api, "APP_PUSH", "t", "c", "app://x/{{trackingLink}}").code()).isEqualTo(30002);

        Response created = create(api, "APP_PUSH", "{{campaignName}} 開搶", "Hi {{nickname}}，點 {{trackingLink}}",
                "app://campaign/{{campaignId}}#top");
        assertThat(created.code()).as(created.toString()).isZero();
        assertThat(created.<List<String>>read("$.data.variables"))
                .containsExactly("campaignName", "nickname", "trackingLink", "campaignId");
        String id = created.read("$.data.id");

        Response preview = api.operator(HttpMethod.POST, "/api/v1/admin/templates/" + id + "/preview",
                Map.of("variables", Map.of("campaignName", "雙 11", "campaignId", "9")));
        assertThat(preview.<String>read("$.data.title")).isEqualTo("雙 11 開搶");
        assertThat(preview.<String>read("$.data.link")).isEqualTo("app://campaign/9?mkt_msg=0#top");
        assertThat(preview.<String>read("$.data.content")).isEqualTo("Hi {{nickname}}，點 app://campaign/9?mkt_msg=0#top");
        assertThat(preview.<List<String>>read("$.data.missingVariables")).containsExactly("nickname");

        Response list = api.operator(HttpMethod.GET, "/api/v1/admin/templates?channel=APP_PUSH&keyword=tpl!", null);
        assertThat(list.<Integer>read("$.data.total")).isGreaterThanOrEqualTo(1);
        assertThat(api.operator(HttpMethod.DELETE, "/api/v1/admin/templates/" + id, null).code()).isZero();
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/templates/" + id, null).code()).isEqualTo(30001);
    }

    @Test
    void channelRateLimitsAreAdminOnlyAndValidated() {
        Api api = new Api(rest);
        Response current = api.admin(HttpMethod.GET, "/api/v1/admin/reach-settings/channel-rate-limit", "ADMIN",
                null);
        assertThat(current.<Integer>read("$.data.SMS")).isEqualTo(50);
        assertThat(api.operator(HttpMethod.PUT, "/api/v1/admin/reach-settings/channel-rate-limit",
                Map.of("SMS", 10)).status()).isEqualTo(403);
        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/reach-settings/channel-rate-limit", "ADMIN",
                Map.of("SMS", 10)).code()).as("every channel is required").isEqualTo(30030);
        Map<String, Integer> rates = Map.of("APP_PUSH", 800, "SMS", 60, "EMAIL", 100, "IN_APP", 2000);
        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/reach-settings/channel-rate-limit", "ADMIN", rates)
                .<Integer>read("$.data.APP_PUSH")).isEqualTo(800);
        assertThat(api.admin(HttpMethod.GET, "/api/v1/admin/reach-settings/channel-rate-limit", "ADMIN", null)
                .<Integer>read("$.data.IN_APP")).isEqualTo(2000);
    }

    private static Response create(Api api, String channel, String title, String content, String link) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "tpl!" + channel);
        body.put("channel", channel);
        body.put("title", title);
        body.put("content", content);
        body.put("link", link);
        return api.operator(HttpMethod.POST, "/api/v1/admin/templates", body);
    }
}
