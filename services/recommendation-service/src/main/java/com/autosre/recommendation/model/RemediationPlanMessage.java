package com.autosre.recommendation.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * Remediation plan message consumed from the ai-agent-service Kafka topic.
 *
 * <p>Bounded context: {@code recommendation-service}</p>
 *
 * @param planId               unique identifier of the remediation plan
 * @param agentId              specialist agent that produced the plan
 * @param alertId              triggering anomaly alert identifier
 * @param serviceId            affected service identifier
 * @param actionsJson          JSON array of remediation actions
 * @param confidenceScore      base confidence score from the agent
 * @param rootCause            identified root cause
 * @param hasRunbookMatch      whether relevant runbooks matched the incident
 * @param isCritical           whether the incident is critical severity
 * @param similarIncidentCount number of similar historical incidents
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RemediationPlanMessage(
        UUID planId,
        String agentId,
        String alertId,
        String serviceId,
        String actionsJson,
        double confidenceScore,
        String rootCause,
        boolean hasRunbookMatch,
        @JsonProperty("isCritical") boolean isCritical,
        int similarIncidentCount
) {
}
