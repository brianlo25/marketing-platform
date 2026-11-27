package com.example.marketing.campaign.infrastructure.mq;

import com.example.marketing.api.campaign.ParticipationEvent;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.participation.Deduction;
import com.example.marketing.campaign.domain.participation.ParticipationRequest;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.campaign.domain.port.ParticipationMessagePort;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.trace.TracePropagation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionListener;
import org.apache.rocketmq.client.producer.TransactionMQProducer;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * {@link ParticipationMessagePort} on a RocketMQ transaction producer (ADR-0002, docs/design/04-mq.md section 7):
 * half message → local transaction = {@code participate.lua} → COMMIT (deducted) / ROLLBACK (rejected) /
 * UNKNOWN (outcome unknown). The broker's check-back asks whether the journal holds the participation.
 */
@Component
public class RocketMqParticipationMessenger implements ParticipationMessagePort, TransactionListener, SmartLifecycle {

    public static final String PRODUCER_GROUP = "PID_CAMPAIGN_PARTICIPATION_TX";
    /** Without a journal entry this long after the half message, the deduction did not happen. */
    static final Duration ROLLBACK_AFTER = Duration.ofSeconds(10);
    private static final Logger log = LoggerFactory.getLogger(RocketMqParticipationMessenger.class);

    private final ParticipationCache cache;
    private final ObjectMapper objectMapper;
    private final TracePropagation tracePropagation;
    private final Clock clock;
    private final String nameServer;
    private final int sendTimeoutMillis;
    private TransactionMQProducer producer;
    private volatile boolean running;

    public RocketMqParticipationMessenger(ParticipationCache cache, ObjectMapper objectMapper,
                                          ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator,
                                          Clock clock, @Value("${rocketmq.name-server}") String nameServer,
                                          @Value("${mkt.campaign.participation.send-timeout:1s}")
                                          Duration sendTimeout) {
        this.cache = cache;
        this.objectMapper = objectMapper;
        this.tracePropagation = new TracePropagation(tracer, propagator);
        this.clock = clock;
        this.nameServer = nameServer;
        this.sendTimeoutMillis = (int) sendTimeout.toMillis();
    }

    @Override
    public Deduction sendAndDeduct(ParticipationRequest request, Supplier<Deduction> deduction) {
        Message message = toMessage(request);
        LocalTransaction local = new LocalTransaction(deduction);
        TransactionSendResult result;
        try {
            result = producer.sendMessageInTransaction(message, local);
        } catch (MQClientException | RuntimeException e) {
            if (local.executed) {
                throw new DeductionUncertainException("Transaction end failed after the deduction ran", e);
            }
            throw new BizException(CampaignErrorCode.PARTICIPATION_SYSTEM_BUSY, null, null, e);
        }
        if (!local.executed) {
            // half message not stored (send status not OK): nothing was deducted
            log.warn("Participation half message not sent: {}", result.getSendStatus());
            throw new BizException(CampaignErrorCode.PARTICIPATION_SYSTEM_BUSY);
        }
        if (local.error != null) {
            throw new DeductionUncertainException("Deduction outcome unknown", local.error);
        }
        if (result.getSendStatus() != SendStatus.SEND_OK) {
            log.warn("Participation {} half message status {}", request.participationId(), result.getSendStatus());
        }
        return local.result;
    }

    @Override
    public LocalTransactionState executeLocalTransaction(Message message, Object arg) {
        LocalTransaction local = (LocalTransaction) arg;
        local.executed = true;
        try {
            local.result = local.deduction.get();
            return local.result.succeeded() ? LocalTransactionState.COMMIT_MESSAGE
                    : LocalTransactionState.ROLLBACK_MESSAGE;
        } catch (RuntimeException e) {
            local.error = e;
            return LocalTransactionState.UNKNOW;
        }
    }

    /**
     * Broker check-back for half messages whose COMMIT / ROLLBACK was lost.
     */
    @Override
    public LocalTransactionState checkLocalTransaction(MessageExt message) {
        try {
            long campaignId = Long.parseLong(message.getUserProperty(ParticipationEvent.PROPERTY_CAMPAIGN_ID));
            long participationId = Long.parseLong(message.getKeys());
            if (cache.journal(campaignId, participationId).isPresent()) {
                return LocalTransactionState.COMMIT_MESSAGE;
            }
            long ageMillis = clock.millis() - message.getBornTimestamp();
            return ageMillis > ROLLBACK_AFTER.toMillis() ? LocalTransactionState.ROLLBACK_MESSAGE
                    : LocalTransactionState.UNKNOW;
        } catch (RuntimeException e) {
            log.warn("Participation check-back failed for {}", message.getKeys(), e);
            return LocalTransactionState.UNKNOW;
        }
    }

    private Message toMessage(ParticipationRequest request) {
        ParticipationEvent event = new ParticipationEvent(request.participationId(), request.campaignId(),
                request.userId(), request.playType().name(),
                request.candidatePrizeId() == 0 ? null : request.candidatePrizeId(), request.bizDate(),
                request.idempotencyKey(), request.clientIp(), request.deviceId(), request.requestedAt());
        MqEnvelope<ParticipationEvent> envelope = new MqEnvelope<>(request.participationId(),
                ParticipationEvent.EVENT_TYPE, request.requestedAt(), "campaign-service",
                MqEnvelope.CURRENT_SCHEMA_VERSION, event);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(envelope);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        Message message = new Message(MqTopics.CAMPAIGN_PARTICIPATED, request.playType().name(),
                Long.toString(request.participationId()), body);
        message.putUserProperty(ParticipationEvent.PROPERTY_CAMPAIGN_ID, Long.toString(request.campaignId()));
        tracePropagation.currentHeaders().forEach(message::putUserProperty);
        return message;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        TransactionMQProducer txProducer = new TransactionMQProducer(PRODUCER_GROUP);
        txProducer.setNamesrvAddr(nameServer);
        txProducer.setSendMsgTimeout(sendTimeoutMillis);
        txProducer.setRetryTimesWhenSendFailed(1);
        txProducer.setTransactionListener(this);
        txProducer.setExecutorService(new ThreadPoolExecutor(2, 4, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(2000), runnable -> {
                    Thread thread = new Thread(runnable, "participation-tx-check");
                    thread.setDaemon(true);
                    return thread;
                }));
        try {
            txProducer.start();
        } catch (MQClientException e) {
            throw new IllegalStateException("Cannot start participation transaction producer", e);
        }
        producer = txProducer;
        running = true;
    }

    @Override
    public synchronized void stop() {
        if (running) {
            running = false;
            producer.shutdown();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static final class LocalTransaction {

        private final Supplier<Deduction> deduction;
        private volatile boolean executed;
        private volatile Deduction result;
        private volatile RuntimeException error;

        private LocalTransaction(Supplier<Deduction> deduction) {
            this.deduction = deduction;
        }
    }
}
