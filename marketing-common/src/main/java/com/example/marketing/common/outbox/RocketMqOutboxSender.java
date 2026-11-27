package com.example.marketing.common.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;

/**
 * Sends outbox records with the plain RocketMQ producer: topic, tag and keys from the record, the envelope as the
 * body, and the captured trace headers as user properties.
 */
public class RocketMqOutboxSender implements OutboxSender {

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;
    private final long timeoutMillis;

    public RocketMqOutboxSender(DefaultMQProducer producer, ObjectMapper objectMapper, Duration timeout) {
        this.producer = producer;
        this.objectMapper = objectMapper;
        this.timeoutMillis = timeout.toMillis();
    }

    @Override
    public void send(OutboxMessage message, OutboxPayload payload) throws Exception {
        Message msg = new Message(message.getTopic(), message.getTag(), message.getMsgKey(),
                objectMapper.writeValueAsBytes(payload.body()));
        payload.headers().forEach(msg::putUserProperty);
        producer.send(msg, timeoutMillis);
    }
}
