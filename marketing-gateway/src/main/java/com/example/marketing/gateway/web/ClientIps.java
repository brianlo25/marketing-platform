package com.example.marketing.gateway.web;

import java.net.InetSocketAddress;
import org.springframework.http.server.reactive.ServerHttpRequest;

/**
 * The client IP (docs/design/01-architecture.md section 6): behind the K8s ingress, the first entry of
 * {@code X-Forwarded-For}; otherwise the connection address.
 */
public class ClientIps {

    static final String FORWARDED_FOR = "X-Forwarded-For";
    private static final int MAX_LENGTH = 45;

    private final boolean trustForwardedFor;

    public ClientIps(boolean trustForwardedFor) {
        this.trustForwardedFor = trustForwardedFor;
    }

    public String of(ServerHttpRequest request) {
        if (trustForwardedFor) {
            String forwarded = request.getHeaders().getFirst(FORWARDED_FOR);
            if (forwarded != null && !forwarded.isBlank()) {
                String first = forwarded.split(",", 2)[0].trim();
                if (!first.isEmpty() && first.length() <= MAX_LENGTH && first.matches("[0-9A-Fa-f:.]+")) {
                    return first;
                }
            }
        }
        InetSocketAddress remote = request.getRemoteAddress();
        if (remote == null) {
            return null;
        }
        return remote.getAddress() != null ? remote.getAddress().getHostAddress() : remote.getHostString();
    }
}
