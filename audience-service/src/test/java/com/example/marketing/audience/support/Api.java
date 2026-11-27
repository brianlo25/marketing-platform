package com.example.marketing.audience.support;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Small HTTP client for integration tests; admin calls carry the gateway identity headers.
 */
public class Api {

    private final TestRestTemplate rest;

    public Api(TestRestTemplate rest) {
        this.rest = rest;
    }

    public Response admin(HttpMethod method, String path, String role, Object body) {
        return admin(method, path, role, body, Map.of());
    }

    public Response admin(HttpMethod method, String path, String role, Object body, Map<String, String> headers) {
        HttpHeaders http = new HttpHeaders();
        http.setContentType(MediaType.APPLICATION_JSON);
        http.set("X-Admin-Id", "op-" + role.toLowerCase());
        http.set("X-Admin-Role", role);
        headers.forEach(http::set);
        return exchange(method, path, new HttpEntity<>(body, http));
    }

    public Response operator(HttpMethod method, String path, Object body) {
        return admin(method, path, "OPERATOR", body);
    }

    /**
     * Internal (service-to-service) call without identity headers.
     */
    public Response internal(HttpMethod method, String path, Object body) {
        HttpHeaders http = new HttpHeaders();
        http.setContentType(MediaType.APPLICATION_JSON);
        return exchange(method, path, new HttpEntity<>(body, http));
    }

    public Response exchange(HttpMethod method, String path, HttpEntity<?> entity) {
        ResponseEntity<String> response = rest.exchange(path, method, entity, String.class);
        return new Response(response.getStatusCode().value(), JsonPath.parse(response.getBody()));
    }

    public record Response(int status, DocumentContext json) {

        public <T> T read(String path) {
            return json.read(path);
        }

        public int code() {
            return json.read("$.code", Integer.class);
        }

        public String id() {
            return json.read("$.data.audience.id");
        }

        @Override
        public String toString() {
            return status + " " + json.jsonString();
        }
    }
}
