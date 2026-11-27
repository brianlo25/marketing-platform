package com.example.marketing.reach.application;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.reach.domain.message.ConversionRepository;
import com.example.marketing.reach.domain.message.ConversionRepository.Attributable;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.task.ConversionGoal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Last-click attribution within 72 hours (PRD RCH-019, 6.17; design README C2, C3): a paid order goes to the
 * latest clicked message of an ORDER_PAID-goal task, a participation (WIN or MISS) to the latest clicked message of
 * a task whose goal is that campaign. {@code uk_type_ref} counts an event once; a message counts its first
 * conversion.
 */
@Service
public class ConversionService {

    static final Duration WINDOW = Duration.ofHours(72);

    private final ConversionRepository conversions;
    private final MessageRepository messages;
    private final ReachOutbox outbox;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ConversionService(ConversionRepository conversions, MessageRepository messages, ReachOutbox outbox,
                             IdGenerator idGenerator, TransactionTemplate tx, Clock clock) {
        this.conversions = conversions;
        this.messages = messages;
        this.outbox = outbox;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.clock = clock;
    }

    public Optional<Long> orderPaid(long userId, long orderId, BigDecimal amount, Instant paidAt) {
        return attribute(ConversionGoal.ORDER_PAID, orderId, userId, null, amount, paidAt);
    }

    public Optional<Long> participated(long userId, long participationId, long campaignId, Instant at) {
        return attribute(ConversionGoal.CAMPAIGN_PARTICIPATION, participationId, userId, campaignId, BigDecimal.ZERO,
                at);
    }

    /**
     * @return the converted message, empty when nothing is attributable or the event was already counted
     */
    private Optional<Long> attribute(ConversionGoal goal, long refId, long userId, Long campaignId,
                                     BigDecimal amount, Instant at) {
        Instant when = (at == null ? clock.instant() : at).truncatedTo(ChronoUnit.MILLIS);
        Optional<Attributable> found = conversions.findAttributable(userId, goal, campaignId, when.minus(WINDOW),
                when);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Attributable target = found.get();
        Boolean converted = tx.execute(s -> {
            if (!conversions.insert(idGenerator.nextId(), target.messageId(), target.taskId(), userId, goal, refId,
                    amount == null ? BigDecimal.ZERO : amount, when, clock.instant().truncatedTo(ChronoUnit.MILLIS))) {
                return false;
            }
            messages.markConverted(target.messageId(), when);
            outbox.recordsChanged(List.of(target.messageId()));
            return true;
        });
        return Boolean.TRUE.equals(converted) ? Optional.of(target.messageId()) : Optional.empty();
    }
}
