package com.example.marketing.api;

/**
 * Service names used for discovery (Spring Cloud Kubernetes service names) and Feign clients.
 */
public final class ServiceNames {

    public static final String GATEWAY = "marketing-gateway";
    public static final String CAMPAIGN = "campaign-service";
    public static final String AUDIENCE = "audience-service";
    public static final String REACH = "reach-service";
    public static final String MOCK = "mock-service";

    private ServiceNames() {
    }
}
