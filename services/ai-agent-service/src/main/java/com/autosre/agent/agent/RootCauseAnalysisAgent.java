package com.autosre.agent.agent;

import com.autosre.agent.model.RootCauseAnalysis;
import com.autosre.agent.rag.IncidentMemoryService;
import com.autosre.agent.rag.RunbookRetrievalService;
import com.autosre.agent.tool.KubernetesQueryTool;
import com.autosre.agent.tool.MetricsQueryTool;
import com.autosre.common.model.Severity;
import com.autosre.common.util.JsonUtils;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * LangChain4j-powered root cause analysis agent that uses RAG to retrieve
 * relevant runbooks and historical incidents, then performs structured analysis
 * to produce a {@link RootCauseAnalysis} with confidence scoring.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 *
 * @see RootCauseAnalysis
 * @see BaseAgent
 */
@Component
public class RootCauseAnalysisAgent extends BaseAgent implements RootCauseAgent {

    private static final Logger LOG = LoggerFactory.getLogger(RootCauseAnalysisAgent.class);
    private static final String SYSTEM_PROMPT = """
            You are a Site Reliability Engineer (SRE) with deep expertise in distributed systems,
            Kubernetes, Apache Kafka, and incident root cause analysis. Your task is to analyze
            anomaly alerts and determine the root cause with high confidence.

            You have access to:
            - Real-time service metrics (CPU, memory, latency, error rate)
            - Kubernetes pod status and events
            - Relevant runbooks from our knowledge base
            - Historical incidents with similar patterns

            Output your analysis as a JSON object with the following structure:
            {
              "rootCause": "brief description of the root cause",
              "affectedComponents": ["component1", "component2"],
              "confidenceScore": 0.85,
              "recommendedActions": ["action1", "action2"],
              "evidenceSummary": "key evidence supporting this conclusion"
            }

            Guidelines:
            - confidenceScore must be between 0.0 and 1.0
            - Be conservative if evidence is ambiguous; prefer lower confidence
            - Consider similar historical incidents when determining root cause
            - Focus on actionable, specific root causes
            """;

    private final ChatLanguageModel chatModel;

    public RootCauseAnalysisAgent(
            ChatLanguageModel chatModel,
            IncidentMemoryService memoryService,
            RunbookRetrievalService runbookService,
            KubernetesQueryTool kubernetesTool,
            MetricsQueryTool metricsTool) {
        super(chatModel, memoryService, runbookService, kubernetesTool, metricsTool);
        this.chatModel = chatModel;
    }

    @Override
    protected String buildSystemPrompt() {
        return SYSTEM_PROMPT;
    }

    @Override
    public String getAgentName() {
        return "RootCauseAnalysisAgent";
    }

    /**
     * Performs structured root cause analysis for the given anomaly alert.
     * Enriches context from vector DB and returns a {@link RootCauseAnalysis}.
     *
     * @param alertId unique identifier of the anomaly alert
     * @param serviceId the affected service identifier
     * @param severity the severity of the anomaly
     * @param anomalyDescription plain-language description of the observed anomaly
     * @return structured root cause analysis with confidence score
     */
    @Override
    public RootCauseAnalysis analyze(
            String alertId,
            String serviceId,
            Severity severity,
            String anomalyDescription) {

        LOG.info("Starting RCA for alertId={}, service={}, severity={}",
                alertId, serviceId, severity);
        logExecutionEvent("STARTED", alertId, anomalyDescription);

        try {
            String context = buildContextPrompt(alertId, serviceId, severity, anomalyDescription);
            String userPrompt = buildUserPrompt(context, anomalyDescription);

            var response = chatModel.generate(List.of(
                    new SystemMessage(buildSystemPrompt()),
                    new UserMessage(userPrompt)
            ));

            String rawResponse = response != null && response.content() != null
                    ? response.content().text() : "";

            RootCauseAnalysis rca = parseResponse(rawResponse, alertId, serviceId, severity);

            if (rca != null) {
                try {
                    memoryService.store(rca);
                } catch (Exception storeError) {
                    LOG.error("Failed to store RCA in incident memory for alertId={}: {}",
                            alertId, storeError.getMessage(), storeError);
                }
                storeContext(alertId,
                        List.of("Gathered metrics, Kubernetes state, runbooks and historical incidents",
                                "Queried LLM for structured root cause analysis",
                                String.format("Parsed rootCause with confidence=%.2f", rca.confidenceScore())),
                        JsonUtils.toJson(rca));
                logExecutionEvent("COMPLETED", alertId,
                        String.format("rootCause=%s, confidence=%.2f",
                                rca.rootCause(), rca.confidenceScore()));
                return rca;
            }

            RootCauseAnalysis fallback = createDefaultRca(alertId, serviceId, severity, anomalyDescription);
            storeContext(alertId, List.of("LLM response did not contain a valid RCA"),
                    JsonUtils.toJson(fallback));
            return fallback;

        } catch (Exception e) {
            LOG.error("RCA failed for alertId={}", alertId, e);
            logExecutionEvent("FAILED", alertId, e.getMessage());
            RootCauseAnalysis fallback = createDefaultRca(alertId, serviceId, severity, anomalyDescription);
            storeContext(alertId, List.of("RCA execution failed: " + e.getMessage()),
                    JsonUtils.toJson(fallback));
            return fallback;
        }
    }

    /**
     * Builds the user prompt with the gathered context.
     */
    private String buildUserPrompt(String context, String anomalyDescription) {
        return String.format("""
                Analyze the following incident and determine the root cause:

                INCIDENT:
                %s

                CONTEXT DATA:
                %s

                Based on the service metrics, pod status, events, relevant runbooks,
                and historical incidents provided above, identify the root cause
                and provide your analysis in JSON format.
                """, anomalyDescription, context);
    }

    /**
     * Parses the LLM JSON response into a RootCauseAnalysis record.
     */
    private RootCauseAnalysis parseResponse(
            String rawResponse,
            String alertId,
            String serviceId,
            Severity severity) {

        if (rawResponse == null || rawResponse.isBlank()) {
            LOG.warn("Empty RCA response for alertId={}", alertId);
            return null;
        }

        try {
            LOG.debug("Parsing RCA response: {}", rawResponse);

            RcaPayload payload = JsonUtils.fromJson(rawResponse, RcaPayload.class);

            if (payload != null && payload.rootCause() != null && !payload.rootCause().isBlank()) {
                return new RootCauseAnalysis(
                        payload.rootCause(),
                        payload.affectedComponents(),
                        clampConfidence(payload.confidenceScore()),
                        payload.recommendedActions(),
                        payload.evidenceSummary(),
                        alertId,
                        serviceId,
                        severity,
                        Instant.now());
            }

            LOG.warn("Failed to parse valid RCA from response for alertId={}", alertId);
            return extractFromText(rawResponse, alertId, serviceId, severity);

        } catch (Exception e) {
            LOG.warn("JSON parse failed for RCA alertId={}, attempting extraction: {}", alertId, e.getMessage());

            return extractFromText(rawResponse, alertId, serviceId, severity);
        }
    }

    /**
     * Clamps a model-provided confidence score into the valid [0.0, 1.0] range.
     */
    private double clampConfidence(Double confidenceScore) {
        if (confidenceScore == null || confidenceScore.isNaN()) {
            return 0.5;
        }
        return Math.max(0.0, Math.min(1.0, confidenceScore));
    }

    /**
     * JSON payload produced by the LLM. The correlation fields
     * (alertId, serviceId, severity, analyzedAt) are owned by this service and
     * rehydrated from the request arguments rather than trusted from the model.
     */
    record RcaPayload(
            String rootCause,
            List<String> affectedComponents,
            Double confidenceScore,
            List<String> recommendedActions,
            String evidenceSummary) {
    }

    /**
     * Fallback: extracts RCA fields from plain text response.
     */
    private RootCauseAnalysis extractFromText(
            String rawResponse,
            String alertId,
            String serviceId,
            Severity severity) {

        LOG.info("Using fallback extraction for alertId={}", alertId);

        String rootCause = extractField(rawResponse, "rootCause");
        List<String> components = extractListField(rawResponse, "affectedComponents");
        double confidence = extractConfidence(rawResponse);
        List<String> actions = extractListField(rawResponse, "recommendedActions");
        String evidence = extractField(rawResponse, "evidenceSummary");

        return new RootCauseAnalysis(
                rootCause != null ? rootCause : "Unable to determine root cause",
                components,
                confidence,
                actions,
                evidence != null ? evidence : rawResponse,
                alertId,
                serviceId,
                severity,
                Instant.now()
        );
    }

    private String extractField(String text, String fieldName) {
        String pattern = "\"" + fieldName + "\"\\s*:\\s*\"([^\"]+)\"";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(pattern).matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private List<String> extractListField(String text, String fieldName) {
        String pattern = "\"" + fieldName + "\"\\s*:\\s*\\[(.*?)\\]";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(pattern, java.util.regex.Pattern.DOTALL).matcher(text);
        if (matcher.find()) {
            String content = matcher.group(1);
            java.util.regex.Pattern itemPattern = java.util.regex.Pattern.compile("\"([^\"]+)\"");
            java.util.regex.Matcher itemMatcher = itemPattern.matcher(content);
            List<String> items = new ArrayList<>();
            while (itemMatcher.find()) {
                items.add(itemMatcher.group(1));
            }
            return items;
        }
        return List.of();
    }

    private double extractConfidence(String text) {
        String pattern = "\"confidenceScore\"\\s*:\\s*([\\d.]+)";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(pattern).matcher(text);
        if (matcher.find()) {
            try {
                return clampConfidence(Double.parseDouble(matcher.group(1)));
            } catch (NumberFormatException e) {
                return 0.5;
            }
        }
        return 0.5;
    }

    /**
     * Creates a default RCA when analysis fails.
     */
    private RootCauseAnalysis createDefaultRca(
            String alertId,
            String serviceId,
            Severity severity,
            String anomalyDescription) {
        return new RootCauseAnalysis(
                "Root cause analysis inconclusive - manual review required",
                List.of(serviceId),
                0.3,
                List.of("Investigate manually", "Review recent deployments", "Check monitoring dashboards"),
                "RCA failed to produce valid analysis. Default response returned.",
                alertId,
                serviceId,
                severity,
                Instant.now()
        );
    }
}