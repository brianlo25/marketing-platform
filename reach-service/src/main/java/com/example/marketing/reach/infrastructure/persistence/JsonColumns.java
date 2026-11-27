package com.example.marketing.reach.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * JSON columns used by the MapStruct converter ({@code variables}, {@code params}).
 */
@Component
public class JsonColumns {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<LinkedHashMap<String, String>> STRING_MAP = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public JsonColumns(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String writeList(List<String> values) {
        return write(values == null ? List.of() : values);
    }

    public List<String> readList(String json) {
        return json == null ? List.of() : List.copyOf(read(json, STRING_LIST));
    }

    public String writeMap(Map<String, String> values) {
        return write(values == null ? Map.of() : values);
    }

    public Map<String, String> readMap(String json) {
        return json == null ? Map.of() : read(json, STRING_MAP);
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable JSON column", e);
        }
    }
}
