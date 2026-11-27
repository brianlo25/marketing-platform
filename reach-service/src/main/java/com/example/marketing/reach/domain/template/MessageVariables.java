package com.example.marketing.reach.domain.template;

import java.util.HashMap;
import java.util.Map;

/**
 * Builds the variable values of one message (docs/design/03-api.md section 3.1). Priority: system > event > task
 * parameters > user data.
 *
 * <ul>
 *   <li>{@code messageId}: the message id.</li>
 *   <li>{@code trackingLink}: the template link (rendered), or else the task parameter {@code link}, with
 *       {@code mkt_msg={messageId}} appended; absent when neither exists.</li>
 *   <li>{@code nickname}: from the member system.</li>
 * </ul>
 */
public final class MessageVariables {

    public static final String MESSAGE_ID = "messageId";
    public static final String TRACKING_LINK = "trackingLink";
    public static final String NICKNAME = "nickname";
    public static final String LINK_PARAM = "link";
    public static final String TRACKING_PARAMETER = "mkt_msg";

    private MessageVariables() {
    }

    /**
     * Renders the template for one recipient.
     *
     * @param event event variables ({@code null} for scheduled tasks)
     */
    public static Rendered render(MessageTemplate template, long messageId, Map<String, String> taskParams,
                                  Map<String, String> event, String nickname) {
        Map<String, String> values = new HashMap<>();
        if (nickname != null) {
            values.put(NICKNAME, nickname);
        }
        if (taskParams != null) {
            values.putAll(taskParams);
        }
        if (event != null) {
            values.putAll(event);
        }
        values.put(MESSAGE_ID, Long.toString(messageId));

        TemplateText.Rendered link = TemplateText.render(template.getLink(), values);
        String base = link.text() != null ? link.text() : values.get(LINK_PARAM);
        String tracked = base == null || base.isBlank() ? null : withTracking(base, messageId);
        if (tracked != null) {
            values.put(TRACKING_LINK, tracked);
        }
        MessageTemplate.Rendering rendering = template.render(values);
        java.util.Set<String> missing = new java.util.LinkedHashSet<>(link.missing());
        missing.addAll(rendering.missing());
        return new Rendered(rendering.title(), rendering.content(), template.getLink() == null ? null : tracked,
                missing);
    }

    static String withTracking(String link, long messageId) {
        int hash = link.indexOf('#');
        String head = hash < 0 ? link : link.substring(0, hash);
        String fragment = hash < 0 ? "" : link.substring(hash);
        String separator = head.contains("?") ? (head.endsWith("?") || head.endsWith("&") ? "" : "&") : "?";
        return head + separator + TRACKING_PARAMETER + "=" + messageId + fragment;
    }

    /**
     * @param link    the message link (template link plus tracking), {@code null} when the template has none
     * @param missing variables without a value
     */
    public record Rendered(String title, String content, String link, java.util.Set<String> missing) {

        public boolean complete() {
            return missing.isEmpty();
        }
    }
}
