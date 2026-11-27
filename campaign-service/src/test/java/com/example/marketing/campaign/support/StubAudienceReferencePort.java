package com.example.marketing.campaign.support;

import com.example.marketing.campaign.domain.model.AudienceLock;
import com.example.marketing.campaign.domain.port.AudienceReferencePort;
import com.example.marketing.campaign.infrastructure.remote.UnavailableAudienceReferenceAdapter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;

/**
 * Test double for audience-service (implemented in M3). By default behaves like the production placeholder
 * (lock fails with {@code AUDIENCE_REFERENCE_FAILED}); tests can make it return a lock.
 */
@TestComponent
@Primary
public class StubAudienceReferencePort implements AudienceReferencePort {

    private final AudienceReferencePort unavailable = new UnavailableAudienceReferenceAdapter();
    private volatile AudienceLock lock;
    private final List<Long> released = new CopyOnWriteArrayList<>();

    public void willLock(AudienceLock lock) {
        this.lock = lock;
    }

    public void reset() {
        this.lock = null;
        released.clear();
    }

    public List<Long> released() {
        return released;
    }

    @Override
    public AudienceLock lock(long audienceId, long campaignId) {
        AudienceLock current = lock;
        return current == null ? unavailable.lock(audienceId, campaignId) : current;
    }

    @Override
    public void release(long audienceId, long campaignId) {
        released.add(campaignId);
    }
}
