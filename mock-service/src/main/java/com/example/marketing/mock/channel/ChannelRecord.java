package com.example.marketing.mock.channel;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code mock_channel_record}: a message the simulated provider accepted (recipient masked).
 */
@Getter
@Setter
public class ChannelRecord {

    private Long id;
    private String channel;
    private Long messageId;
    private String providerMsgId;
    private String recipient;
    private String title;
    private String content;
    private String link;
    private String result;
    private String deliveryResult;
    private Instant createdAt;
}
