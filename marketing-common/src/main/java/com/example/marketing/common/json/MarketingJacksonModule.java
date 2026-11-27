package com.example.marketing.common.json;

import com.example.marketing.common.time.BusinessClock;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * JSON conventions from docs/design/01-architecture.md section 9:
 * <ul>
 *   <li>{@code Long}/{@code long} are written as strings (Snowflake IDs exceed JavaScript's safe integer range);
 *       use {@code int} for counts.</li>
 *   <li>{@link Instant} is written as ISO-8601 with the business offset {@code +08:00} and must be read with an
 *       explicit offset (or {@code Z}).</li>
 * </ul>
 */
public class MarketingJacksonModule extends SimpleModule {

    public MarketingJacksonModule() {
        super("MarketingJacksonModule");
        addSerializer(Long.class, ToStringSerializer.instance);
        addSerializer(Long.TYPE, ToStringSerializer.instance);
        addSerializer(Instant.class, new BusinessInstantSerializer());
        addDeserializer(Instant.class, new OffsetInstantDeserializer());
    }

    static final class BusinessInstantSerializer extends JsonSerializer<Instant> {
        @Override
        public void serialize(Instant value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
            gen.writeString(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value.atZone(BusinessClock.ZONE)));
        }
    }

    static final class OffsetInstantDeserializer extends JsonDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser parser, DeserializationContext ctxt) throws IOException {
            if (parser.currentToken() != JsonToken.VALUE_STRING) {
                return (Instant) ctxt.handleUnexpectedToken(Instant.class, parser);
            }
            String text = parser.getText().trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
            } catch (DateTimeParseException ex) {
                return (Instant) ctxt.handleWeirdStringValue(Instant.class, text,
                        "expected ISO-8601 date-time with offset, e.g. 2026-11-11T10:00:00+08:00");
            }
        }
    }
}
