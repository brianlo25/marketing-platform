package com.example.marketing.common.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MarketingJacksonModuleTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .registerModule(new MarketingJacksonModule());

    record Sample(Long id, long ref, int count, Instant at) {
    }

    @Test
    void writesLongsAsStringsAndInstantInTaipeiOffset() throws Exception {
        Sample sample = new Sample(1855000000000000001L, 9007199254740993L, 3,
                Instant.parse("2026-11-11T02:00:00Z"));

        String json = mapper.writeValueAsString(sample);

        assertThat(json).isEqualTo("{\"id\":\"1855000000000000001\",\"ref\":\"9007199254740993\",\"count\":3,"
                + "\"at\":\"2026-11-11T10:00:00+08:00\"}");
    }

    @Test
    void readsLongsFromStringsOrNumbersAndInstantWithAnyOffset() throws Exception {
        Sample fromString = mapper.readValue(
                "{\"id\":\"1855000000000000001\",\"ref\":\"7\",\"count\":1,\"at\":\"2026-11-11T10:00:00+08:00\"}",
                Sample.class);
        Sample fromNumber = mapper.readValue(
                "{\"id\":1855000000000000001,\"ref\":7,\"count\":1,\"at\":\"2026-11-11T02:00:00Z\"}",
                Sample.class);

        assertThat(fromString).isEqualTo(fromNumber);
        assertThat(fromString.at()).isEqualTo(Instant.parse("2026-11-11T02:00:00Z"));
    }

    @Test
    void rejectsDateTimeWithoutOffset() {
        assertThatThrownBy(() -> mapper.readValue(
                "{\"id\":\"1\",\"ref\":\"1\",\"count\":1,\"at\":\"2026-11-11T10:00:00\"}", Sample.class))
                .isInstanceOf(InvalidFormatException.class)
                .hasMessageContaining("offset");
    }
}
