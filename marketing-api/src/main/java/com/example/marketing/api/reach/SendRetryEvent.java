package com.example.marketing.api.reach;

/**
 * {@code MKT_REACH_DELAYED} tag {@code SEND_RETRY} (docs/design/04-mq.md section 4.2): send the message again at
 * the timer delivery time. Keys: {@code messageId}.
 *
 * @param attempt retry number (1-based); 0 for a postponement that does not count as a retry
 */
public record SendRetryEvent(Long messageId, int attempt) {

    public static final String TAG = "SEND_RETRY";
}
