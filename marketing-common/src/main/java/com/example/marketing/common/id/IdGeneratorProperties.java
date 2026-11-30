package com.example.marketing.common.id;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code mkt.id.*} settings.
 *
 * @param enabled       whether to create the {@link IdGenerator} bean (the gateway disables it)
 * @param workerId      fixed worker ID; when absent the ID is leased from the database (ADR-0012)
 * @param leaseTtl      lease TTL, judged by the database clock
 * @param renewInterval how often the lease is renewed
 * @param maxStaleness  how long ID generation continues without a successful renewal
 */
@ConfigurationProperties(prefix = "mkt.id")
public record IdGeneratorProperties(Boolean enabled, Integer workerId, Duration leaseTtl,
                                    Duration renewInterval, Duration maxStaleness) {

    public IdGeneratorProperties {
        enabled = enabled == null || enabled;
        leaseTtl = leaseTtl == null ? Duration.ofSeconds(60) : leaseTtl;
        renewInterval = renewInterval == null ? Duration.ofSeconds(20) : renewInterval;
        maxStaleness = maxStaleness == null ? Duration.ofSeconds(40) : maxStaleness;
    }
}
