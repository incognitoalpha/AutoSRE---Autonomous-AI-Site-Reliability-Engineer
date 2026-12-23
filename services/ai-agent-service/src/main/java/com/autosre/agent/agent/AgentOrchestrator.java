package com.autosre.agent.agent;

import com.autosre.agent.model.RemediationPlan;
import com.autosre.common.model.Severity;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Orchestrates specialist agents to handle anomaly alerts in parallel.
 * Receives root cause analysis and selects appropriate agents based on
 * affected components and root cause classification. Runs agents concurrently
 * via CompletableFuture and merges their RemediationPlan results.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 *
 * @see RemediationPlan
 * @see SpecialistAgent
 */
@Service
public class AgentOrchestrator {

    private static final Logger LOG = LoggerFactory.getLogger(AgentOrchestrator.class);
    private static final long AGENT_TIMEOUT_SECONDS = 30;

    private final List<SpecialistAgent> specialistAgents;
    private final ExecutorService executor;

    /**
     * Creates the orchestrator with the registered specialist agents.
     *
     * @param specialistAgents all specialist agents available for orchestration
     */
    public AgentOrchestrator(List<SpecialistAgent> specialistAgents) {
        this.specialistAgents = specialistAgents == null ? List.of() : List.copyOf(specialistAgents);
        int poolSize = Math.max(1, this.specialistAgents.size());
        AtomicInteger threadCounter = new AtomicInteger(1);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "agent-orchestrator-" + threadCounter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = Executors.newFixedThreadPool(poolSize, threadFactory);
        LOG.info("AgentOrchestrator initialized with {} specialist agents: {}",
                this.specialistAgents.size(),
                this.specialistAgents.stream()
                        .map(SpecialistAgent::getAgentName)
                        .toList());
    }

    /**
     * Shuts down the bounded agent execution pool when the application stops.
     */
    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /**
     * Orchestrates specialist agents for the given incident context.
     * Runs applicable agents in parallel and collects their remediation plans.
     *
     * @param alertId the anomaly alert identifier
     * @param serviceId the affected service identifier
     * @param severity the severity of the anomaly
     * @param anomalyType the type of anomaly detected
     * @param anomalyDescription plain-language description of the anomaly
     * @param rootCause the identified root cause from RootCauseAgent
     * @return list of remediation plans from applicable specialist agents
     */
    public List<RemediationPlan> orchestrate(
            String alertId,
            String serviceId,
            Severity severity,
            String anomalyType,
            String anomalyDescription,
            String rootCause) {

        LOG.info("Orchestrating agents for alertId={}, service={}, type={}",
                alertId, serviceId, anomalyType);

        List<SpecialistAgent> applicableAgents = findApplicableAgents(anomalyType, rootCause);

        if (applicableAgents.isEmpty()) {
            LOG.info("No applicable agents for alertId={}", alertId);
            return List.of();
        }

        LOG.info("Selected {} applicable agents for alertId={}: {}",
                applicableAgents.size(), alertId,
                applicableAgents.stream()
                        .map(SpecialistAgent::getAgentName)
                        .toList());

        return runAgentsInParallel(alertId, serviceId, severity,
                anomalyDescription, rootCause, applicableAgents);
    }

    /**
     * Finds specialist agents applicable to the given anomaly type and root cause.
     */
    private List<SpecialistAgent> findApplicableAgents(String anomalyType, String rootCause) {
        List<SpecialistAgent> applicable = new ArrayList<>();

        for (SpecialistAgent agent : specialistAgents) {
            try {
                if (agent.isApplicable(anomalyType, rootCause)) {
                    applicable.add(agent);
                    LOG.debug("Agent {} is applicable", agent.getAgentName());
                }
            } catch (Exception e) {
                LOG.warn("Applicability check failed for agent {}: {}",
                        agent.getAgentName(), e.getMessage(), e);
            }
        }

        return applicable;
    }

    /**
     * Runs applicable agents in parallel using CompletableFuture with a single
     * deadline shared across all agents.
     */
    private List<RemediationPlan> runAgentsInParallel(
            String alertId,
            String serviceId,
            Severity severity,
            String anomalyDescription,
            String rootCause,
            List<SpecialistAgent> agents) {

        List<CompletableFuture<RemediationPlan>> futures = new ArrayList<>();

        for (SpecialistAgent agent : agents) {
            CompletableFuture<RemediationPlan> future = CompletableFuture.supplyAsync(() -> {
                try {
                    LOG.info("Starting agent {} for alertId={}", agent.getAgentName(), alertId);
                    RemediationPlan plan = agent.analyze(
                            alertId,
                            serviceId,
                            severity,
                            anomalyDescription,
                            rootCause
                    );
                    if (plan == null) {
                        LOG.warn("Agent {} returned no remediation plan for alertId={}",
                                agent.getAgentName(), alertId);
                        return null;
                    }
                    LOG.info("Agent {} completed for alertId={}: planId={}",
                            agent.getAgentName(), alertId, plan.planId());
                    return plan;
                } catch (Exception e) {
                    LOG.error("Agent {} failed for alertId={}: {}",
                            agent.getAgentName(), alertId, e.getMessage(), e);
                    return null;
                }
            }, executor);

            futures.add(future);
        }

        List<RemediationPlan> plans = new ArrayList<>();
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(AGENT_TIMEOUT_SECONDS);

        for (int i = 0; i < futures.size(); i++) {
            CompletableFuture<RemediationPlan> future = futures.get(i);
            SpecialistAgent agent = agents.get(i);
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                future.cancel(true);
                LOG.error("Agent {} timed out: orchestration deadline of {}s exceeded",
                        agent.getAgentName(), AGENT_TIMEOUT_SECONDS);
                continue;
            }
            try {
                RemediationPlan plan = future.get(remainingNanos, TimeUnit.NANOSECONDS);
                if (plan != null) {
                    plans.add(plan);
                }
            } catch (TimeoutException e) {
                future.cancel(true);
                LOG.error("Agent {} timed out after {}s", agent.getAgentName(), AGENT_TIMEOUT_SECONDS);
            } catch (InterruptedException e) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                LOG.error("Orchestration interrupted while waiting for agent {}", agent.getAgentName());
                for (int remaining = i + 1; remaining < futures.size(); remaining++) {
                    futures.get(remaining).cancel(true);
                }
                break;
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                LOG.error("Agent {} failed: {}", agent.getAgentName(), cause.getMessage(), cause);
            }
        }

        LOG.info("Orchestration complete for alertId={}: {} plans produced",
                alertId, plans.size());
        return plans;
    }

    /**
     * Returns the list of registered specialist agents.
     *
     * @return registered agent names
     */
    public List<String> getRegisteredAgents() {
        return specialistAgents.stream()
                .map(SpecialistAgent::getAgentName)
                .toList();
    }

    /**
     * Returns the count of registered specialist agents.
     *
     * @return number of registered agents
     */
    public int getAgentCount() {
        return specialistAgents.size();
    }
}
