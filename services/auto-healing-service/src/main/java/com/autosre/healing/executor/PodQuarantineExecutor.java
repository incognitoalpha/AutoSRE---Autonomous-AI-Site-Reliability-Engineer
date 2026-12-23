package com.autosre.healing.executor;

import com.autosre.common.exception.AgentExecutionException;
import com.autosre.healing.model.HealingOutcomeEvent;
import com.autosre.healing.model.RemediationAction;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/**
 * Quarantines a Kubernetes pod by labelling it so that it is isolated from
 * normal service traffic and flagged for investigation. The pod is not deleted
 * so operators can inspect its state and logs.
 *
 * <p>Bounded context: {@code auto-healing-service}</p>
 */
@Component
public final class PodQuarantineExecutor implements HealingActionExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(PodQuarantineExecutor.class);
    private static final String QUARANTINE_LABEL = "autosre.io/quarantined";

    private final KubernetesClient kubernetesClient;

    /**
     * Creates the quarantine executor.
     *
     * @param kubernetesClient client used to patch pod metadata
     */
    public PodQuarantineExecutor(KubernetesClient kubernetesClient) {
        this.kubernetesClient = kubernetesClient;
    }

    @Override
    public String actionType() {
        return "QUARANTINE_POD";
    }

    @Override
    public HealingOutcomeEvent execute(RemediationAction.Action action) throws AgentExecutionException {
        if (action == null) {
            throw new AgentExecutionException("Quarantine action must not be null");
        }
        long startTime = System.currentTimeMillis();
        String podName = action.target();
        if (podName == null || podName.isBlank()) {
            throw new AgentExecutionException("Quarantine action target pod must not be blank");
        }
        Map<String, String> parameters = action.parameters() == null
                ? Map.of()
                : action.parameters();
        String planId = parameters.getOrDefault("planId", "unknown");
        String namespace = parameters.getOrDefault("namespace", "default");

        LOG.info("Executing QUARANTINE_POD action: pod={}, namespace={}", podName, namespace);

        try {
            Pod existing = kubernetesClient.pods()
                    .inNamespace(namespace)
                    .withName(podName)
                    .get();
            if (existing == null) {
                throw new AgentExecutionException(
                        "Pod not found: " + podName + " in namespace: " + namespace);
            }

            kubernetesClient.pods()
                    .inNamespace(namespace)
                    .withName(podName)
                    .edit(pod -> new PodBuilder(pod)
                            .editMetadata()
                            .addToLabels(QUARANTINE_LABEL, "true")
                            .endMetadata()
                            .build());

            LOG.info("Pod quarantined successfully: pod={}, namespace={}", podName, namespace);
            return HealingOutcomeEvent.builder()
                    .planId(planId)
                    .actionType(actionType())
                    .target(podName)
                    .success(true)
                    .executedAt(Instant.now().toEpochMilli())
                    .durationMs(System.currentTimeMillis() - startTime)
                    .build();
        } catch (AgentExecutionException e) {
            throw e;
        } catch (Exception e) {
            LOG.error("Pod quarantine failed: pod={}", podName, e);
            return HealingOutcomeEvent.builder()
                    .planId(planId)
                    .actionType(actionType())
                    .target(podName)
                    .success(false)
                    .executedAt(Instant.now().toEpochMilli())
                    .durationMs(System.currentTimeMillis() - startTime)
                    .errorMessage(e.getMessage())
                    .build();
        }
    }
}
