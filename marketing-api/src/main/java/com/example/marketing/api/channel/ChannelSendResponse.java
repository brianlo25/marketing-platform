package com.example.marketing.api.channel;

/**
 * The provider accepted the message; the delivery result follows as an {@code MKT_REACH_RECEIPT} receipt.
 */
public record ChannelSendResponse(String providerMsgId) {
}
