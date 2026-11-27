package com.example.marketing.campaign.infrastructure.config;

import com.example.marketing.api.audience.AudienceInternalClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Feign clients used by campaign-service (wrapped by adapters in {@code infrastructure.remote}).
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = AudienceInternalClient.class)
public class RemoteClientsConfiguration {
}
