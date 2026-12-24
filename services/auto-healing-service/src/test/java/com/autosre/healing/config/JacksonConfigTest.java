package com.autosre.healing.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.autosre.healing.model.RemediationAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JacksonConfigTest {

    private final JacksonConfig config = new JacksonConfig();

    @Test
    @DisplayName("provides a non-null mapper that parses remediation actions")
    void providesMapperThatParsesRemediationActions() throws Exception {
        ObjectMapper mapper = config.objectMapper();
        assertNotNull(mapper);

        String json = """
                {"planId":"plan-1","agentId":"ScalingAgent","actions":[
                  {"actionType":"SCALE_DEPLOYMENT","target":"web","parameters":{"replicas":"2"}}
                ],"approvalTier":"AUTO","confidenceScore":0.95}
                """;

        RemediationAction action = mapper.readValue(json, RemediationAction.class);

        assertEquals("plan-1", action.planId());
        assertEquals(List.of(new RemediationAction.Action(
                        "SCALE_DEPLOYMENT", "web", java.util.Map.of("replicas", "2"))),
                action.actions());
    }

    @Test
    @DisplayName("tolerates unknown fields in remediation payloads")
    void toleratesUnknownFields() throws Exception {
        ObjectMapper mapper = config.objectMapper();

        RemediationAction action = mapper.readValue(
                "{\"planId\":\"plan-2\",\"actions\":[],\"futureField\":true}",
                RemediationAction.class);

        assertEquals("plan-2", action.planId());
        assertEquals(true, action.actions().isEmpty());
        assertNotNull(action);
    }
}
