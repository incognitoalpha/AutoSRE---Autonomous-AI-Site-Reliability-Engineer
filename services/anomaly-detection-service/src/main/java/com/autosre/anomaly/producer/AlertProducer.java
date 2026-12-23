package com.autosre.anomaly.producer;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import com.autosre.common.exception.AgentExecutionException;
import com.autosre.common.model.AnomalyAlert;

/**
 * Publishes anomaly alerts to the Kafka anomalies topic.
 * Ensures structured JSON output and proper trace context propagation.
 *
 * <p>Bounded context: {@code anomaly-detection-service}</p>
 */
@Component
public class AlertProducer {

    private static final Logger LOG = LoggerFactory.getLogger(AlertProducer.class);
    private static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(10);
    private static final String AGENT_ID = "anomaly-detection-service";

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final String anomalyTopic;

    /**
     * Creates an alert producer.
     *
     * @param kafkaTemplate the Kafka template used to send alerts
     * @param anomalyTopic the destination anomalies topic
     */
    public AlertProducer(
            KafkaTemplate<String, Object> kafkaTemplate,
            @Value("${autosre.kafka.topics.anomalies}") String anomalyTopic) {
        this.kafkaTemplate = kafkaTemplate;
        this.anomalyTopic = anomalyTopic;
    }

    /**
     * Publishes an anomaly alert to Kafka asynchronously.
     *
     * @param alert the anomaly alert to publish
     * @throws AgentExecutionException if the alert cannot be queued for publishing
     */
    public void publishAlert(AnomalyAlert alert) {
        if (alert == null) {
            throw new IllegalArgumentException("AnomalyAlert must not be null");
        }
        LOG.info("Publishing anomaly alert: alertId={}, service={}, severity={}, metric={}",
            alert.alertId(), alert.serviceId(), alert.severity(), alert.metricName());

        try {
            CompletableFuture<SendResult<String, Object>> future =
                kafkaTemplate.send(anomalyTopic, alert.serviceId(), alert);

            future.whenComplete((result, ex) -> {
                if (ex != null) {
                    LOG.error("Failed to publish alert {}: {}",
                        alert.alertId(), ex.getMessage(), ex);
                } else {
                    LOG.debug("Alert {} published to partition {} at offset {}",
                        alert.alertId(),
                        result.getRecordMetadata().partition(),
                        result.getRecordMetadata().offset());
                }
            });
        } catch (Exception e) {
            LOG.error("Error sending alert to Kafka: {}", e.getMessage(), e);
            throw new AgentExecutionException(AGENT_ID,
                "Failed to publish anomaly alert " + alert.alertId(), e);
        }
    }

    /**
     * Publishes an anomaly alert synchronously (blocking) with a bounded timeout.
     * Use this when confirmation is required before proceeding.
     *
     * @param alert the anomaly alert to publish
     * @throws AgentExecutionException if publishing fails or times out
     */
    public void publishAlertSync(AnomalyAlert alert) {
        if (alert == null) {
            throw new IllegalArgumentException("AnomalyAlert must not be null");
        }
        LOG.info("Publishing anomaly alert (sync): alertId={}, service={}, severity={}",
            alert.alertId(), alert.serviceId(), alert.severity());

        try {
            SendResult<String, Object> result =
                kafkaTemplate.send(anomalyTopic, alert.serviceId(), alert)
                    .get(PUBLISH_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);

            LOG.info("Alert {} published successfully to partition {} at offset {}",
                alert.alertId(),
                result.getRecordMetadata().partition(),
                result.getRecordMetadata().offset());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.error("Interrupted while publishing alert {} synchronously: {}",
                alert.alertId(), e.getMessage(), e);
            throw new AgentExecutionException(AGENT_ID,
                "Interrupted while publishing anomaly alert " + alert.alertId(), e);
        } catch (Exception e) {
            LOG.error("Failed to publish alert {} synchronously: {}",
                alert.alertId(), e.getMessage(), e);
            throw new AgentExecutionException(AGENT_ID,
                "Failed to publish anomaly alert synchronously " + alert.alertId(), e);
        }
    }
}
