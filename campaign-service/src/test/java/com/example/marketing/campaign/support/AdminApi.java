package com.example.marketing.campaign.support;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Small HTTP client for the admin API in integration tests; sends the gateway identity headers.
 */
public class AdminApi {

    private final TestRestTemplate rest;

    public AdminApi(TestRestTemplate rest) {
        this.rest = rest;
    }

    public Response call(HttpMethod method, String path, String adminId, String role, Object body) {
        return call(method, path, adminId, role, body, Map.of());
    }

    public Response call(HttpMethod method, String path, String adminId, String role, Object body,
                         Map<String, String> extraHeaders) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (adminId != null) {
            headers.set("X-Admin-Id", adminId);
        }
        if (role != null) {
            headers.set("X-Admin-Role", role);
        }
        extraHeaders.forEach(headers::set);
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
        return new Response(response.getStatusCode().value(), JsonPath.parse(response.getBody()));
    }

    public Response get(String path, String adminId, String role) {
        return call(HttpMethod.GET, path, adminId, role, null);
    }

    public Response post(String path, String adminId, String role, Object body) {
        return call(HttpMethod.POST, path, adminId, role, body);
    }

    /**
     * A complete COUPON_CLAIM draft that passes submit validation.
     */
    public static Map<String, Object> couponClaim(String name, Instant startAt, Instant endAt) {
        Map<String, Object> coupon = new LinkedHashMap<>();
        coupon.put("type", "FIXED_AMOUNT");
        coupon.put("faceValue", 100.00);
        coupon.put("minSpend", 500.00);
        coupon.put("validity", Map.of("type", "RELATIVE", "days", 7));
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", name);
        request.put("description", "integration test");
        request.put("playType", "COUPON_CLAIM");
        request.put("startAt", iso(startAt));
        request.put("endAt", iso(endAt));
        request.put("budgetAmount", 10000.00);
        request.put("eligibility", Map.of("newCustomerOnly", true));
        request.put("limits", Map.of("total", 1));
        request.put("prizes", List.of(Map.of("name", "100 off", "stockTotal", 100, "coupon", coupon)));
        return request;
    }

    public static String iso(Instant instant) {
        return instant.atOffset(ZoneOffset.ofHours(8)).toString();
    }

    public record Response(int status, DocumentContext json) {

        public <T> T read(String path) {
            return json.read(path);
        }

        public int code() {
            return json.read("$.code", Integer.class);
        }

        @Override
        public String toString() {
            return status + " " + json.jsonString();
        }
    }
}
