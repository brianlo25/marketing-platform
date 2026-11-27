package com.example.marketing.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

class ClientIpsTest {

    private static final InetSocketAddress REMOTE = new InetSocketAddress("10.0.0.9", 40000);

    @Test
    void forwardedForIsUsedOnlyWhenTrusted() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/").remoteAddress(REMOTE)
                .header("X-Forwarded-For", "203.0.113.7, 10.0.0.1").build();
        assertThat(new ClientIps(true).of(request)).isEqualTo("203.0.113.7");
        assertThat(new ClientIps(false).of(request)).as("not behind the ingress: the connection")
                .isEqualTo("10.0.0.9");
    }

    @Test
    void malformedForwardedForFallsBackToTheConnection() {
        ClientIps ips = new ClientIps(true);
        assertThat(ips.of(MockServerHttpRequest.get("/").remoteAddress(REMOTE)
                .header("X-Forwarded-For", "evil<script>").build())).isEqualTo("10.0.0.9");
        assertThat(ips.of(MockServerHttpRequest.get("/").remoteAddress(REMOTE)
                .header("X-Forwarded-For", " ").build())).isEqualTo("10.0.0.9");
        assertThat(ips.of(MockServerHttpRequest.get("/").remoteAddress(REMOTE)
                .header("X-Forwarded-For", "2001:db8::1").build())).isEqualTo("2001:db8::1");
    }
}
