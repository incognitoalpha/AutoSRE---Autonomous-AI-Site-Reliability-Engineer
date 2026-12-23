package com.autosre.agent.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * Cross-service Kafka contract published by {@code ai-agent-service} and
 * consumed by {@code recommendation-service} for confidence scoring and
 * approval-gate routing.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 *
 * @param planId              unique identifier of the remediation plan
 * @param agentId             specialist agent that produced the plan
 * @param alertId             triggering anomaly alert identifier
 * @param serviceId           affected service identifier
 * @param actionsJson         JSON array of remediation actions
 * @param confidenceScore     RCA confidence score in the range [0.0, 1.0]
 * @param rootCause           root cause text used by scoring rules
 * @param hasRunbookMatch     whether relevant runbooks matched the incident
 * @param isCritical          whether the triggering alert is critical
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

    /**
     * Validates and normalizes the plan message before publication.
     */
    public RemediationPlanMessage {
        if (planId == null) {
            throw new IllegalArgumentException("planId must not be null");
        }
        agentId = agentId != null ? agentId : "";
        alertId = alertId != null ? alertId : "";
        serviceId = serviceId != null ? serviceId : "";
        actionsJson = actionsJson != null ? actionsJson : "[]";
        rootCause = rootCause != null ? rootCause : "";
        confidenceScore = Double.isFinite(confidenceScore)
                ? Math.max(0.0, Math.min(1.0, confidenceScore))
                : 0.5;
        similarIncidentCount = Math.max(0, similarIncidentCount);
    }
}
