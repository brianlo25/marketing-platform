package com.example.marketing.reach.support;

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
 * Small HTTP client for integration tests; calls carry the gateway identity headers.
 */
public class Api {

    private final TestRestTemplate rest;

    public Api(TestRestTemplate rest) {
        this.rest = rest;
    }

    public Response admin(HttpMethod method, String path, String role, Object body) {
        HttpHeaders http = new HttpHeaders();
        http.setContentType(MediaType.APPLICATION_JSON);
        http.set("X-Admin-Id", "op-" + role.toLowerCase());
        http.set("X-Admin-Role", role);
        return exchange(method, path, new HttpEntity<>(body, http));
    }

    public Response operator(HttpMethod method, String path, Object body) {
        return admin(method, path, "OPERATOR", body);
    }

    public Response app(HttpMethod method, String path, long userId) {
        return app(method, path, userId, method == HttpMethod.GET ? null : Map.of());
    }

    public Response app(HttpMethod method, String path, long userId, Object body) {
        HttpHeaders http = new HttpHeaders();
        http.setContentType(MediaType.APPLICATION_JSON);
        http.set("X-User-Id", Long.toString(userId));
        return exchange(method, path, new HttpEntity<>(body, http));
    }

    private Response exchange(HttpMethod method, String path, HttpEntity<?> entity) {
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

        @Override
        public String toString() {
            return status + " " + json.jsonString();
        }
    }
}
