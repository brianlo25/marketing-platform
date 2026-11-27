package com.example.marketing.reach.domain.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.error.BizException;
import com.example.marketing.reach.domain.ReachErrorCode;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Template syntax, channel rules and variable sources (PRD RCH-001～003, 6.18).
 */
class TemplateRulesTest {

    private static final Instant NOW = Instant.parse("2026-11-28T02:00:00Z");

    @Test
    void placeholdersAreParsedAndRendered() {
        assertThat(TemplateText.variables("Hi {{ nickname }}, {{a1_b}} and {{nickname}} }} done"))
                .containsExactly("nickname", "a1_b");
        TemplateText.Rendered rendered = TemplateText.render("{{x}}-{{y}}", Map.of("x", "1"));
        assertThat(rendered.text()).isEqualTo("1-{{y}}");
        assertThat(rendered.missing()).containsExactly("y");
        assertThatThrownBy(() -> TemplateText.variables("{{1abc}}")).isInstanceOf(TemplateSyntaxException.class);
        assertThatThrownBy(() -> TemplateText.variables("{{a}")).isInstanceOf(TemplateSyntaxException.class);
        assertThatThrownBy(() -> TemplateText.variables("{{" + "a".repeat(33) + "}}"))
                .isInstanceOf(TemplateSyntaxException.class);
        assertThatThrownBy(() -> TemplateText.variables("{{a + b}}")).isInstanceOf(TemplateSyntaxException.class);
    }

    @Test
    void channelRulesAreEnforcedOnSave() {
        assertCode(() -> create(Channel.SMS, "title", "c", null), ReachErrorCode.TEMPLATE_INVALID);
        assertCode(() -> create(Channel.SMS, null, "x".repeat(71), null), ReachErrorCode.TEMPLATE_CONTENT_TOO_LONG);
        assertCode(() -> create(Channel.APP_PUSH, null, "c", null), ReachErrorCode.TEMPLATE_INVALID);
        assertCode(() -> create(Channel.APP_PUSH, "t".repeat(51), "c", null),
                ReachErrorCode.TEMPLATE_CONTENT_TOO_LONG);
        assertCode(() -> create(Channel.EMAIL, "s", "c", "https://x"), ReachErrorCode.TEMPLATE_INVALID);
        assertCode(() -> create(Channel.IN_APP, "t", "c", "app://{{trackingLink}}"),
                ReachErrorCode.TEMPLATE_VARIABLE_INVALID);
        assertCode(() -> create(Channel.IN_APP, "t", "{{bad name}}", null), ReachErrorCode.TEMPLATE_VARIABLE_INVALID);

        MessageTemplate sms = create(Channel.SMS, " ", "{{code}} 優惠 {{trackingLink}}", null);
        assertThat(sms.getTitle()).isNull();
        assertThat(sms.getVariables()).containsExactly("code", "trackingLink");
        MessageTemplate changed = sms.change("renamed", null, "only {{code}}", null, TemplateStatus.DISABLED, NOW);
        assertThat(changed.getChannel()).isEqualTo(Channel.SMS);
        assertThat(changed.getVariables()).containsExactly("code");
        assertThat(changed.active()).isFalse();
    }

    @Test
    void variablesFollowTheirPriorityAndTheTrackingLink() {
        MessageTemplate push = create(Channel.APP_PUSH, "{{campaignName}}", "Hi {{nickname}} {{messageId}}",
                "app://c/{{campaignId}}?from=push");
        MessageVariables.Rendered rendered = MessageVariables.render(push, 77L,
                Map.of("campaignName", "雙 11", "campaignId", "5", "nickname", "task wins over user", "messageId", "x"),
                null, "小明");
        assertThat(rendered.title()).isEqualTo("雙 11");
        assertThat(rendered.content()).as("task params override user data; system variables override all")
                .isEqualTo("Hi task wins over user 77");
        assertThat(rendered.link()).isEqualTo("app://c/5?from=push&mkt_msg=77");
        assertThat(rendered.complete()).isTrue();

        MessageTemplate sms = create(Channel.SMS, null, "{{trackingLink}}", null);
        assertThat(MessageVariables.render(sms, 8L, Map.of("link", "https://s.example/a#b"), null, null).content())
                .as("SMS uses the task link").isEqualTo("https://s.example/a?mkt_msg=8#b");
        MessageVariables.Rendered missing = MessageVariables.render(sms, 8L, Map.of(), null, null);
        assertThat(missing.missing()).containsExactly("trackingLink");

        MessageTemplate inApp = create(Channel.IN_APP, "t", "c {{couponName}}", null);
        assertThat(MessageVariables.render(inApp, 1L, Map.of("couponName", "task"), Map.of("couponName", "event"),
                null).content()).as("event variables override task params").isEqualTo("c event");
        assertThat(MessageVariables.render(inApp, 1L, Map.of(), null, null).link()).isNull();
    }

    private static MessageTemplate create(Channel channel, String title, String content, String link) {
        return MessageTemplate.create(1L, "tpl", channel, title, content, link, "op", NOW);
    }

    private static void assertCode(Runnable call, ReachErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
