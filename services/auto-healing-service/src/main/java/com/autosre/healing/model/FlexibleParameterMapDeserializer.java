package com.autosre.healing.model;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Jackson deserializer accepting action parameters either as a JSON object
 * (delivery shape) or as a JSON array of {@code {name, value}} objects
 * (recommendation-service shape).
 *
 * <p>Bounded context: {@code auto-healing-service}</p>
 */
final class FlexibleParameterMapDeserializer extends JsonDeserializer<Map<String, String>> {

    @Override
    public Map<String, String> deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        JsonNode node = parser.getCodec().readTree(parser);
        Map<String, String> parameters = new LinkedHashMap<>();
        if (node == null || node.isNull() || node.isMissingNode()) {
            return parameters;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                JsonNode value = entry.getValue();
                parameters.put(entry.getKey(), value == null || value.isNull() ? null : value.asText());
            });
            return parameters;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item == null || item.isNull()) {
                    continue;
                }
                if (item.isObject()) {
                    JsonNode nameNode = item.get("name");
                    if (nameNode == null || nameNode.isNull()) {
                        continue;
                    }
                    String name = nameNode.asText();
                    if (name.isBlank()) {
                        continue;
                    }
                    JsonNode valueNode = item.get("value");
                    parameters.put(name, valueNode == null || valueNode.isNull() ? null : valueNode.asText());
                } else if (item.isTextual()) {
                    parameters.put(item.asText(), "");
                }
            }
        }
        return parameters;
    }
}
