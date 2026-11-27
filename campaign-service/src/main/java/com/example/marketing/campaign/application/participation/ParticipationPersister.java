package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.participation.JournalEntry;
import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.port.CampaignEventPublisher;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import com.example.marketing.campaign.domain.port.ParticipationRepository.InsertResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes a deduction to the DB (docs/design/01-architecture.md section 3.3): the participation row and, for a WIN,
 * the {@code MKT_REWARD_GRANT} outbox event in one transaction; the journal entry is removed after commit.
 * Duplicates (redelivery, reconciliation) are detected by the primary key; a conflict on another unique key
 * (Redis lost an idempotency key or a counter) is left in the journal for reconciliation to revert.
 */
@Service
public class ParticipationPersister {

    private static final Logger log = LoggerFactory.getLogger(ParticipationPersister.class);

    private final ParticipationRepository repository;
    private final ParticipationCache cache;
    private final CampaignEventPublisher events;
    private final TransactionTemplate tx;

    public ParticipationPersister(ParticipationRepository repository, ParticipationCache cache,
                                  CampaignEventPublisher events, TransactionTemplate tx) {
        this.repository = repository;
        this.cache = cache;
        this.events = events;
        this.tx = tx;
    }

    /**
     * Persists the participation recorded in the journal.
     *
     * @throws JournalMissingException when neither the journal nor the DB has it (retried, then DLQ)
     */
    public InsertResult persistFromJournal(long campaignId, long participationId, String clientIp,
                                           String deviceId) {
        JournalEntry entry = cache.journal(campaignId, participationId).orElse(null);
        if (entry == null) {
            if (repository.findById(participationId).isPresent()) {
                return InsertResult.ALREADY_EXISTS;
            }
            throw new JournalMissingException("No journal entry and no record for participation " + participationId);
        }
        return persist(campaignId, entry, Participation.SOURCE_NORMAL, clientIp, deviceId);
    }

    /**
     * @param source {@code NORMAL} or {@code RECONCILE}
     */
    public InsertResult persist(long campaignId, JournalEntry entry, String source, String clientIp,
                                String deviceId) {
        Participation participation = Participation.fromJournal(campaignId, entry, source, clientIp, deviceId);
        InsertResult result = tx.execute(status -> {
            InsertResult inserted = repository.insert(participation);
            if (inserted == InsertResult.INSERTED && participation.isWin()) {
                events.rewardGrant(participation);
            }
            return inserted;
        });
        if (result == InsertResult.CONFLICT) {
            log.warn("Participation {} conflicts with an existing record; left for reconciliation",
                    entry.participationId());
            return result;
        }
        try {
            cache.removeJournal(campaignId, entry.participationId());
        } catch (RuntimeException e) {
            // harmless: reconciliation finds the DB record and drops the journal entry
            log.warn("Cannot remove journal entry {}", entry.participationId(), e);
        }
        return result;
    }

    /**
     * Retryable: the journal may be temporarily unreadable.
     */
    public static class JournalMissingException extends RuntimeException {

        public JournalMissingException(String message) {
            super(message);
        }
    }
}
