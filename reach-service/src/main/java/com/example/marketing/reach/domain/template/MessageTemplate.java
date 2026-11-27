package com.example.marketing.reach.domain.template;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.reach.domain.ReachErrorCode;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Builder;
import lombok.Getter;

/**
 * Message template (PRD RCH-001~003). Lengths are checked on the stored text, placeholders included; the
 * provider rejects a rendered message that ends up too long (not retryable).
 */
@Getter
@Builder(toBuilder = true)
public class MessageTemplate {

    public static final int NAME_MAX = 100;
    public static final int LINK_MAX = 500;

    private final Long id;
    private final String name;
    private final Channel channel;
    private final String title;
    private final String content;
    private final String link;
    private final List<String> variables;
    private final TemplateStatus status;
    private final String createdBy;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final int version;

    public static MessageTemplate create(long id, String name, Channel channel, String title, String content,
                                         String link, String createdBy, Instant now) {
        Contents contents = validate(name, channel, title, content, link);
        return MessageTemplate.builder().id(id).name(name.trim()).channel(channel).title(contents.title())
                .content(content).link(contents.link()).variables(contents.variables())
                .status(TemplateStatus.ACTIVE).createdBy(createdBy).createdAt(now).updatedAt(now).version(0)
                .build();
    }

    /**
     * Replaces the editable fields; the channel cannot change (tasks are bound to it).
     */
    public MessageTemplate change(String name, String title, String content, String link, TemplateStatus status,
                                  Instant now) {
        Contents contents = validate(name, channel, title, content, link);
        return toBuilder().name(name.trim()).title(contents.title()).content(content).link(contents.link())
                .variables(contents.variables()).status(status == null ? this.status : status).updatedAt(now)
                .build();
    }

    public boolean active() {
        return status == TemplateStatus.ACTIVE;
    }

    /**
     * Renders title, content and link with {@code values}; see {@code MessageRenderer} for variable sources.
     */
    public Rendering render(Map<String, String> values) {
        TemplateText.Rendered renderedTitle = TemplateText.render(title, values);
        TemplateText.Rendered renderedContent = TemplateText.render(content, values);
        Set<String> missing = new LinkedHashSet<>(renderedTitle.missing());
        missing.addAll(renderedContent.missing());
        return new Rendering(renderedTitle.text(), renderedContent.text(), missing);
    }

    private static Contents validate(String name, Channel channel, String title, String content, String link) {
        if (name == null || name.isBlank() || name.trim().length() > NAME_MAX) {
            throw invalid(ReachErrorCode.TEMPLATE_INVALID, "name", "is required, at most " + NAME_MAX + " characters");
        }
        if (channel == null) {
            throw invalid(ReachErrorCode.TEMPLATE_INVALID, "channel", "must be APP_PUSH, SMS, EMAIL or IN_APP");
        }
        if (content == null || content.isBlank()) {
            throw invalid(ReachErrorCode.TEMPLATE_INVALID, "content", "is required");
        }
        String storedTitle = blankToNull(title);
        String storedLink = blankToNull(link);
        if (channel.hasTitle() && storedTitle == null) {
            throw invalid(ReachErrorCode.TEMPLATE_INVALID, "title", "is required for " + channel);
        }
        if (!channel.hasTitle() && storedTitle != null) {
            throw invalid(ReachErrorCode.TEMPLATE_INVALID, "title", channel + " has no title");
        }
        if (!channel.hasLink() && storedLink != null) {
            throw invalid(ReachErrorCode.TEMPLATE_INVALID, "link", channel + " has no link; use {{trackingLink}}");
        }
        if (storedTitle != null && storedTitle.length() > channel.titleMax()) {
            throw invalid(ReachErrorCode.TEMPLATE_CONTENT_TOO_LONG, "title",
                    "at most " + channel.titleMax() + " characters for " + channel);
        }
        if (content.length() > channel.contentMax()) {
            throw invalid(ReachErrorCode.TEMPLATE_CONTENT_TOO_LONG, "content",
                    "at most " + channel.contentMax() + " characters for " + channel);
        }
        if (storedLink != null && storedLink.length() > LINK_MAX) {
            throw invalid(ReachErrorCode.TEMPLATE_CONTENT_TOO_LONG, "link", "at most " + LINK_MAX + " characters");
        }
        Set<String> variables = new LinkedHashSet<>();
        variables.addAll(parse("title", storedTitle));
        variables.addAll(parse("content", content));
        Set<String> linkVariables = parse("link", storedLink);
        if (linkVariables.contains(MessageVariables.TRACKING_LINK)) {
            throw invalid(ReachErrorCode.TEMPLATE_VARIABLE_INVALID, "link",
                    "the link cannot use {{trackingLink}}; it is the link itself plus the tracking parameter");
        }
        variables.addAll(linkVariables);
        return new Contents(storedTitle, storedLink, List.copyOf(variables));
    }

    private static Set<String> parse(String field, String text) {
        try {
            return TemplateText.variables(text);
        } catch (TemplateSyntaxException e) {
            throw invalid(ReachErrorCode.TEMPLATE_VARIABLE_INVALID, field, e.getMessage());
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static BizException invalid(ReachErrorCode code, String field, String message) {
        return new BizException(code, field + " " + message, List.of(new FieldViolation(field, message)));
    }

    /**
     * @param missing variables without a value; the message is skipped with {@code MISSING_VARIABLE}
     */
    public record Rendering(String title, String content, Set<String> missing) {
    }

    private record Contents(String title, String link, List<String> variables) {
    }
}
