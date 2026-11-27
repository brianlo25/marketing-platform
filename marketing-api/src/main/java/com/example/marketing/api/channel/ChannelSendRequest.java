package com.example.marketing.api.channel;

/**
 * Body of {@code POST /internal/v1/channels/{channel}/send} (docs/design/03-api.md section 5). The provider
 * de-duplicates by {@code messageId}: sending the same message again returns the first acceptance.
 *
 * @param messageId reach message id, used as the provider's client reference
 * @param recipient push token (APP_PUSH), phone (SMS) or email address (EMAIL)
 * @param title     push title or email subject; {@code null} for SMS
 * @param link      tracked link; push only
 */
public record ChannelSendRequest(Long messageId, String recipient, String title, String content, String link) {
}
