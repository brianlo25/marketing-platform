package com.example.marketing.audience.infrastructure.config;

import com.example.marketing.api.user.MockUserInternalClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Feign clients used by audience-service (wrapped by adapters in {@code infrastructure.remote}).
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = MockUserInternalClient.class)
public class RemoteClientsConfiguration {
}
