package com.example.marketing.common.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Stored form of an outbox message: the message body plus the user properties to send with it
 * (trace context captured when the business transaction ran).
 */
public record OutboxPayload(Map<String, String> headers, JsonNode body) {

    public OutboxPayload {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }
}
