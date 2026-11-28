package com.example.marketing.gateway.config;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The route table (docs/design/03-api.md section 0.1, PRD PLT-003). Services are addressed by name ({@code lb://});
 * discovery resolves them (simple discovery locally, Spring Cloud Kubernetes in the cluster). {@code /internal/**}
 * has no route and is refused by {@link com.example.marketing.gateway.auth.IdentityFilter}.
 */
@Configuration(proxyBeanMethods = false)
public class GatewayRoutes {

    static final String CAMPAIGN = "lb://campaign-service";
    static final String AUDIENCE = "lb://audience-service";
    static final String REACH = "lb://reach-service";
    static final String MOCK = "lb://mock-service";
    // 100,000 ids took ~3.5 minutes on a slow Docker Desktop disk (docs/progress.md known issues)
    static final int IMPORT_TIMEOUT_MS = 600_000;

    @Bean
    public RouteLocator marketingRoutes(RouteLocatorBuilder builder, GatewayProperties properties) {
        RouteLocatorBuilder.Builder routes = builder.routes()
                .route("campaign-admin", r -> r.path("/api/v1/admin/campaigns/**", "/api/v1/admin/blacklist/**",
                        "/api/v1/admin/reconcile-reports/**", "/api/v1/admin/coupons/**",
                        "/api/v1/admin/campaign-settings/**").uri(CAMPAIGN))
                .route("campaign-app", r -> r.path("/api/v1/app/campaigns/**", "/api/v1/app/participations/**",
                        "/api/v1/app/coupons/**").uri(CAMPAIGN))
                // the CSV import (up to 100,000 ids) builds its snapshot in the same call: more time than the default
                .route("audience-import", r -> r.path("/api/v1/admin/audiences/import")
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, IMPORT_TIMEOUT_MS).uri(AUDIENCE))
                .route("audience-admin", r -> r.path("/api/v1/admin/tags/**", "/api/v1/admin/audiences/**",
                        "/api/v1/admin/snapshots/**", "/api/v1/admin/users/**").uri(AUDIENCE))
                .route("reach-admin", r -> r.path("/api/v1/admin/templates/**", "/api/v1/admin/reach-tasks/**",
                        "/api/v1/admin/reach-records/**", "/api/v1/admin/reach-settings/**",
                        "/api/v1/admin/frequency/**").uri(REACH))
                .route("reach-app", r -> r.path("/api/v1/app/inbox/**", "/api/v1/app/reach/**").uri(REACH));
        // platform APIs every service has (DLQ, audit log, ES): /api/v1/admin/{kind}/{service}/** → that service
        serviceScoped(routes, "campaign", CAMPAIGN);
        serviceScoped(routes, "audience", AUDIENCE);
        serviceScoped(routes, "reach", REACH);
        if (properties.mockRoutes()) {
            routes.route("mock", r -> r.path("/mock/**").uri(MOCK));
        }
        return routes.build();
    }

    private static void serviceScoped(RouteLocatorBuilder.Builder routes, String service, String uri) {
        routes.route(service + "-platform", r -> r
                .path("/api/v1/admin/dlq/" + service, "/api/v1/admin/dlq/" + service + "/**",
                        "/api/v1/admin/audit-logs/" + service, "/api/v1/admin/audit-logs/" + service + "/**",
                        "/api/v1/admin/es/" + service + "/**")
                .filters(f -> f.rewritePath("/api/v1/admin/(?<kind>dlq|audit-logs|es)/" + service + "(?<rest>/.*)?",
                        "/api/v1/admin/${kind}${rest}"))
                .uri(uri));
    }
}
