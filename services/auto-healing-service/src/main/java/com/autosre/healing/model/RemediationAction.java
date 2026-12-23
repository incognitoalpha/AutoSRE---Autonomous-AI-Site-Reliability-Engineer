package com.autosre.healing.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.util.Map;

/**
 * Represents an approved remediation recommendation consumed from the
 * {@code autosre.actions.remediation} Kafka topic.
 *
 * <p>Bounded context: {@code auto-healing-service}</p>
 *
 * @param planId        the remediation plan identifier
 * @param agentId       the specialist agent that produced the plan
 * @param actions       ordered list of actions to execute
 * @param approvalTier  the approval tier that released the plan
 * @param confidenceScore the confidence score of the approved recommendation
 * @param approvedAt    epoch milliseconds when the plan was approved
 * @param approvedBy    identifier of the approving user or system
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RemediationAction(
        @JsonProperty("planId") String planId,
        @JsonProperty("agentId") String agentId,
        @JsonProperty("actions") java.util.List<Action> actions,
        @JsonProperty("approvalTier") String approvalTier,
        @JsonProperty("confidenceScore") double confidenceScore,
        @JsonProperty("approvedAt") @JsonDeserialize(using = FlexibleEpochMillisDeserializer.class) long approvedAt,
        @JsonProperty("approvedBy") String approvedBy
) {

    /**
     * A single executable action within a remediation plan. Accepts both the
     * Kafka delivery shape ({@code type} + parameter map) and the
     * recommendation-service shape ({@code actionType} + parameter list).
     *
     * @param type       action type such as {@code SCALE_DEPLOYMENT}
     * @param target     Kubernetes resource or service targeted by the action
     * @param parameters action parameters as a string key/value map
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Action(
            @JsonProperty("type") @JsonAlias("actionType") String type,
            @JsonProperty("target") String target,
            @JsonProperty("parameters")
            @JsonDeserialize(using = FlexibleParameterMapDeserializer.class) java.util.Map<String, String> parameters
    ) {

        /**
         * Normalizes missing parameters to an empty map so executors can read
         * parameters without null checks.
         */
        public Action {
            parameters = parameters == null
                    ? Map.of()
                    : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(parameters));
        }
    }
}
