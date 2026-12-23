package com.autosre.anomaly.consumer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.autosre.anomaly.detector.AnomalyDetector;
import com.autosre.anomaly.model.TelemetryEvent;
import com.autosre.anomaly.producer.AlertProducer;
import com.autosre.common.model.AnomalyAlert;

/**
 * Consumes telemetry metrics from Kafka and runs anomaly detection.
 * Uses a strategy pattern to run multiple detectors and publishes
 * the first anomaly detected.
 *
 * <p>Bounded context: {@code anomaly-detection-service}</p>
 */
@Component
public class MetricsConsumer {

    private static final Logger LOG = LoggerFactory.getLogger(MetricsConsumer.class);
    private static final int MAX_BASELINE_SIZE = 1000;

    private final List<AnomalyDetector> detectors;
    private final AlertProducer alertProducer;
    private final Map<BaselineKey, List<Double>> baselines;
    private final Object baselineLock = new Object();

    /**
     * Creates a metrics consumer.
     *
     * @param detectors the anomaly detectors to run in order
     * @param alertProducer the producer used to publish alerts
     */
    public MetricsConsumer(
            List<AnomalyDetector> detectors,
            AlertProducer alertProducer) {
        this.detectors = List.copyOf(detectors);
        this.alertProducer = alertProducer;
        this.baselines = new ConcurrentHashMap<>();
        LOG.info("MetricsConsumer initialized with {} detectors: {}",
            this.detectors.size(), detectorNames());
    }

    /**
     * Consumes a metric event, evaluates detectors against the current baseline,
     * and updates the baseline with the new value.
     *
     * @param event the telemetry event to process
     */
    @KafkaListener(
        topics = "${autosre.kafka.topics.metrics}",
        groupId = "${autosre.kafka.consumer-groups.metrics-consumer}",
        containerFactory = "metricsListenerContainerFactory"
    )
    public void consume(TelemetryEvent event) {
        if (event == null) {
            LOG.warn("Ignoring null metric event");
            return;
        }
        LOG.debug("Received metric event: service={}, metric={}, value={}",
            event.serviceId(), event.metricName(), event.value());

        try {
            BaselineKey key = new BaselineKey(event.serviceId(), event.metricName());
            List<Double> baselineSnapshot = getBaselineSnapshot(key);

            Optional<AnomalyAlert> alert = Optional.empty();
            for (AnomalyDetector detector : detectors) {
                if (!detector.supports(event.metricName())) {
                    continue;
                }

                if (baselineSnapshot.size() >= detector.getMinBaselineSize()) {
                    alert = detector.detect(event, baselineSnapshot);
                    if (alert.isPresent()) {
                        break;
                    }
                }
            }

            updateBaseline(key, event.value());

            if (alert.isPresent()) {
                AnomalyAlert detected = alert.get();
                LOG.info("Anomaly detected: {}", detected.toAlertSummary());
                alertProducer.publishAlert(detected);
            }
        } catch (RuntimeException e) {
            LOG.error("Error processing metric event for service={}, metric={}: {}",
                event.serviceId(), event.metricName(), e.getMessage(), e);
            throw e;
        }
    }

    private List<Double> getBaselineSnapshot(BaselineKey key) {
        synchronized (baselineLock) {
            List<Double> baseline = baselines.get(key);
            if (baseline == null || baseline.isEmpty()) {
                return List.of();
            }
            return List.copyOf(baseline);
        }
    }

    private void updateBaseline(BaselineKey key, double value) {
        synchronized (baselineLock) {
            List<Double> baseline = baselines.computeIfAbsent(key, k -> new ArrayList<>());
            baseline.add(value);
            if (baseline.size() > MAX_BASELINE_SIZE) {
                baseline.remove(0);
            }
        }
    }

    private String detectorNames() {
        return String.join(", ", detectors.stream()
            .map(AnomalyDetector::getDetectorType)
            .toList());
    }

    /**
     * Returns a snapshot of the current baseline sizes keyed by service and metric.
     *
     * @return map of {@code serviceId:metricName} to sample counts
     */
    public Map<String, Integer> getBaselineSizes() {
        Map<String, Integer> sizes = new LinkedHashMap<>();
        synchronized (baselineLock) {
            baselines.forEach((key, value) -> sizes.put(key.toString(), value.size()));
        }
        return sizes;
    }

    /**
     * Clears all accumulated baselines.
     */
    public void clearBaselines() {
        synchronized (baselineLock) {
            baselines.clear();
        }
    }

    private record BaselineKey(String serviceId, String metricName) {
        @Override
        public String toString() {
            return serviceId + ":" + metricName;
        }
    }
}
