package com.example.marketing.reach.application;

import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.error.BizException;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.ReceiptType;
import com.example.marketing.reach.domain.port.ReachMessaging;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Receipts and user interaction (PRD RCH-009, RCH-010, RCH-014): provider receipts and app opens / clicks move a
 * message forward only ({@code status_rank}); the app endpoints only accept the message owner and answer
 * {@code MESSAGE_NOT_FOUND} otherwise, without telling whether the message exists.
 */
@Service
public class ReceiptService {

    public static final int INBOX_MAX_SIZE = 50;

    private final MessageRepository messages;
    private final ReachMessaging messaging;
    private final ReachOutbox outbox;
    private final SendService sendService;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ReceiptService(MessageRepository messages, ReachMessaging messaging, ReachOutbox outbox,
                          SendService sendService, TransactionTemplate tx, Clock clock) {
        this.sendService = sendService;
        this.messages = messages;
        this.messaging = messaging;
        this.outbox = outbox;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Applies a receipt from {@code MKT_REACH_RECEIPT}; duplicates and stale receipts change nothing.
     *
     * @return {@code true} if the message moved forward
     */
    public boolean apply(long messageId, ReceiptType type, Instant occurredAt, String failReason) {
        Instant at = (occurredAt == null ? clock.instant() : occurredAt).truncatedTo(ChronoUnit.MILLIS);
        Boolean changed = tx.execute(s -> {
            if (!messages.applyReceipt(messageId, type.target(), at, failReason)) {
                return false;
            }
            outbox.recordsChanged(List.of(messageId));
            return true;
        });
        if (Boolean.TRUE.equals(changed) && type == ReceiptType.DELIVERY_FAILED) {
            // a final failure gives the frequency count back (PRD 6.12 rule 5)
            messages.findById(messageId).ifPresent(sendService::releaseFrequency);
        }
        return Boolean.TRUE.equals(changed);
    }

    /**
     * App open / click report: checks the owner and publishes the receipt (applied by the receipt consumer).
     */
    public void report(long userId, long messageId, ReceiptType type) {
        Optional<Long> owner = messages.findOwner(messageId);
        if (owner.isEmpty() || owner.get() != userId) {
            throw new BizException(ReachErrorCode.MESSAGE_NOT_FOUND);
        }
        messaging.receipt(messageId, type, clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    public CursorPage<ReachMessage> inbox(long userId, Long cursor, Integer size) {
        int limit = size == null ? 20 : Math.max(1, Math.min(size, INBOX_MAX_SIZE));
        return messages.inbox(userId, cursor, limit);
    }

    /**
     * Marks an in-app message read (= opened); repeating it is harmless.
     */
    public void read(long userId, long messageId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Boolean ok = tx.execute(s -> {
            if (!messages.markRead(messageId, userId, now)) {
                return false;
            }
            outbox.recordsChanged(List.of(messageId));
            return true;
        });
        if (!Boolean.TRUE.equals(ok)) {
            ReachMessage message = messages.findById(messageId).orElse(null);
            if (message == null || message.getUserId() != userId || message.getChannel() != Channel.IN_APP) {
                throw new BizException(ReachErrorCode.MESSAGE_NOT_FOUND);
            }
        }
    }
}
