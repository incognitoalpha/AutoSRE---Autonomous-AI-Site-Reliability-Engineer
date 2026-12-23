package com.autosre.healing.model;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * Jackson deserializer accepting either an epoch-millisecond number or an
 * ISO-8601 date-time string for approval timestamps.
 *
 * <p>Bounded context: {@code auto-healing-service}</p>
 */
final class FlexibleEpochMillisDeserializer extends JsonDeserializer<Long> {

    @Override
    public Long getNullValue(DeserializationContext context) {
        return 0L;
    }

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        JsonNode node = parser.getCodec().readTree(parser);
        if (node == null || node.isNull() || node.isMissingNode()) {
            return 0L;
        }
        if (node.isNumber()) {
            return node.asLong();
        }
        String text = node.asText("").trim();
        if (text.isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            // Fall through to ISO-8601 parsing.
        }
        try {
            return Instant.parse(text).toEpochMilli();
        } catch (Exception e) {
            return OffsetDateTime.parse(text).toInstant().toEpochMilli();
        }
    }
}
