package com.example.marketing.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;

import com.example.marketing.gateway.support.GatewayTestBase;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The operations console (ADR-0011) is served by the gateway itself: without a token, from the same origin as the
 * APIs, with the security headers; the routed APIs keep their authentication.
 */
class GatewayConsoleIT extends GatewayTestBase {

    private static final Pattern IMPORT = Pattern.compile("from '(\\./|\\.\\./)([^']+)'");

    @Autowired
    private WebTestClient web;

    @Test
    void theConsoleIsServedWithoutAToken() {
        web.get().uri("/console").exchange()
                .expectStatus().isFound()
                .expectHeader().location("/console/index.html");
        String index = web.get().uri("/console/index.html").exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
                .expectHeader().valueMatches("Content-Security-Policy", ".*script-src 'self'.*")
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(index).contains("js/app.js", "css/console.css").doesNotContain("<script>");
        web.get().uri("/console/css/console.css").exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith("text/css");
    }

    @Test
    void everyModuleTheShellImportsIsServed() {
        // walks the import graph from app.js: a missing or misnamed file would break the page in the browser
        List<String> pending = new ArrayList<>(List.of("js/app.js"));
        Set<String> seen = new HashSet<>();
        while (!pending.isEmpty()) {
            String file = pending.remove(0);
            if (!seen.add(file)) {
                continue;
            }
            String source = web.get().uri("/console/" + file).exchange()
                    .expectStatus().isOk()
                    // text/javascript or application/javascript: browsers accept either for module scripts
                    .expectHeader().value(HttpHeaders.CONTENT_TYPE, containsString("javascript"))
                    .expectBody(String.class).returnResult().getResponseBody();
            assertThat(source).as(file).isNotBlank();
            String dir = file.substring(0, file.lastIndexOf('/') + 1);
            Matcher m = IMPORT.matcher(source);
            while (m.find()) {
                String base = m.group(1).equals("./") ? dir : dir.substring(0, dir.lastIndexOf('/', dir.length() - 2) + 1);
                pending.add(base + m.group(2));
            }
        }
        assertThat(seen).contains("js/api.js", "js/ui.js", "js/pages/campaigns.js", "js/pages/rules.js",
                "js/pages/simulator.js");
    }

    @Test
    void missingFilesAreNotFoundAndApisStillNeedTokens() {
        web.get().uri("/console/js/missing.js").exchange()
                .expectStatus().isNotFound();
        web.get().uri("/api/v1/admin/campaigns").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo(90001);
    }
}
