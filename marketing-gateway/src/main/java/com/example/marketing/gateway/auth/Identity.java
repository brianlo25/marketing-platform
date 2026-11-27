package com.example.marketing.gateway.auth;

import com.example.marketing.common.security.Role;
import org.springframework.web.server.ServerWebExchange;

/**
 * Who sent the request, as established by the gateway; stored on the exchange for the rate limits.
 */
public sealed interface Identity {

    String ATTRIBUTE = Identity.class.getName();
    String CLIENT_IP_ATTRIBUTE = Identity.class.getName() + ".clientIp";

    record Admin(String adminId, Role role) implements Identity {
    }

    /**
     * @param deviceId the {@code did} claim, or {@code null}
     */
    record User(long userId, String deviceId) implements Identity {
    }

    static Identity of(ServerWebExchange exchange) {
        return exchange.getAttribute(ATTRIBUTE);
    }

    static String clientIp(ServerWebExchange exchange) {
        return exchange.getAttribute(CLIENT_IP_ATTRIBUTE);
    }
}
