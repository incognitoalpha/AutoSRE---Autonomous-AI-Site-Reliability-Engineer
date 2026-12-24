package com.autosre.agent.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JacksonConfigTest {

    private final JacksonConfig config = new JacksonConfig();

    /** Sample DTO for tolerant deserialization checks. */
    record Sample(String known) {
    }

    @Test
    @DisplayName("serializes instants as ISO-8601 strings")
    void serializesInstantsAsIsoStrings() throws Exception {
        ObjectMapper mapper = config.objectMapper();
        Instant now = Instant.parse("2026-01-02T03:04:05Z");

        String json = mapper.writeValueAsString(Map.of("timestamp", now));

        assertTrue(json.contains("\"2026-01-02T03:04:05Z\""), json);
        assertFalse(json.contains("1704164645"), json);
    }

    @Test
    @DisplayName("ignores unknown properties when deserializing")
    void ignoresUnknownProperties() throws Exception {
        ObjectMapper mapper = config.objectMapper();

        Sample result = mapper.readValue(
                "{\"known\":\"value\",\"unknown\":123}", Sample.class);

        assertEquals("value", result.known());
    }
}
