package com.example.marketing.common.es;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/**
 * An index of a service: its alias, mapping file and mapping version ({@code mappings._meta.version}).
 * Services declare one bean per index; the mapping file lives in {@code resources/es/<alias>.json}.
 *
 * @param alias   name the code reads and writes, e.g. {@code mkt_user_profile}
 * @param version mapping version; bump it whenever the mapping changes
 * @param body    create-index body ({@code settings} + {@code mappings})
 */
public record EsIndexDefinition(String alias, int version, String body, String refreshInterval) {

    public static final String DEFAULT_REFRESH_INTERVAL = "1s";

    public EsIndexDefinition {
        if (!EsIndexNames.ALIAS.matcher(alias).matches()) {
            throw new IllegalArgumentException("Invalid alias " + alias);
        }
        if (version < 1) {
            throw new IllegalArgumentException("Mapping version must be at least 1");
        }
    }

    /**
     * Loads {@code classpath:es/<alias>.json}.
     */
    public static EsIndexDefinition load(String alias) {
        String location = "es/" + alias + ".json";
        try (InputStream in = new ClassPathResource(location).getInputStream()) {
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonNode json = new ObjectMapper().readTree(body);
            JsonNode mappings = json.path("mappings");
            int version = mappings.path("_meta").path("version").asInt(0);
            if (!"strict".equals(mappings.path("dynamic").asText())) {
                throw new IllegalStateException(location + ": mappings.dynamic must be strict (CLAUDE.md 6.7)");
            }
            String refresh = json.path("settings").path("refresh_interval").asText(DEFAULT_REFRESH_INTERVAL);
            return new EsIndexDefinition(alias, version, body, refresh);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + location, e);
        }
    }

    public String physicalIndex() {
        return EsIndexNames.physical(alias, version);
    }

    public String rebuildAlias() {
        return EsIndexNames.rebuildAlias(alias);
    }
}
