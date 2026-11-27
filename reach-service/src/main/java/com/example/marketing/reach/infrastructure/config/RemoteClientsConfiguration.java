package com.example.marketing.reach.infrastructure.config;

import com.example.marketing.api.audience.AudienceReferenceClient;
import com.example.marketing.api.audience.AudienceSnapshotClient;
import com.example.marketing.api.campaign.CampaignInternalClient;
import com.example.marketing.api.channel.MockChannelClient;
import com.example.marketing.api.user.MockUserContactClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Feign clients used by reach-service (wrapped by adapters in {@code infrastructure.remote}); timeouts are keyed
 * by each client's contextId in application.yml.
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {AudienceReferenceClient.class, AudienceSnapshotClient.class,
        com.example.marketing.api.audience.AudienceMatchClient.class,
        CampaignInternalClient.class, MockUserContactClient.class, MockChannelClient.class})
public class RemoteClientsConfiguration {
}
