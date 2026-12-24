package com.autosre.anomaly.consumer;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.autosre.common.model.AnomalyAlert;
import com.autosre.anomaly.model.TelemetryEvent;
import com.autosre.anomaly.producer.AlertProducer;
import com.autosre.common.model.Severity;

/**
 * Consumes telemetry logs from Kafka and detects error patterns.
 * Specifically looks for error keywords and thresholds in log messages.
 *
 * <p>Bounded context: {@code anomaly-detection-service}</p>
 */
@Component
public class LogsConsumer {

    private static final Logger LOG = LoggerFactory.getLogger(LogsConsumer.class);

    private static final List<Pattern> ERROR_PATTERNS = List.of(
        Pattern.compile("(?i)error", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)exception", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)failed", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)fatal", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)timeout", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?i)out of memory", Pattern.CASE_INSENSITIVE)
    );

    private static final int ERROR_THRESHOLD = 10;
    private static final long WINDOW_MS = 60_000;

    private final Map<String, ErrorWindow> errorCounts = new ConcurrentHashMap<>();
    private final AlertProducer alertProducer;
    private final Clock clock;

    /**
     * Creates a logs consumer using the system UTC clock.
     *
     * @param alertProducer the producer used to publish alerts
     */
    @Autowired
    public LogsConsumer(AlertProducer alertProducer) {
        this(alertProducer, Clock.systemUTC());
    }

    /**
     * Creates a logs consumer with an injectable clock (primarily for testing).
     *
     * @param alertProducer the producer used to publish alerts
     * @param clock the clock used to evaluate the sliding window
     */
    public LogsConsumer(AlertProducer alertProducer, Clock clock) {
        this.alertProducer = alertProducer;
        this.clock = clock;
    }

    /**
     * Consumes a log telemetry event and increments the error count for its service
     * when the event is at an error level or the message contains an error pattern.
     *
     * @param event the log telemetry event to process
     */
    @KafkaListener(
        topics = "${autosre.kafka.topics.logs}",
        groupId = "${autosre.kafka.consumer-groups.logs-consumer}",
        containerFactory = "logsListenerContainerFactory"
    )
    public void consume(TelemetryEvent event) {
        if (event == null) {
            LOG.warn("Ignoring null log event");
            return;
        }
        LOG.debug("Received log event: service={}, level={}, message={}",
            event.serviceId(), event.getLabel("level"), event.getLabel("message"));

        try {
            String message = event.getLabel("message");
            String level = event.getLabel("level").toUpperCase(Locale.ROOT);

            if (isErrorLevel(level) || containsErrorPattern(message)) {
                AtomicInteger thresholdCount = new AtomicInteger();
                errorCounts.compute(event.serviceId(), (serviceId, current) -> {
                    long now = clock.millis();
                    int nextCount;
                    long windowStart;
                    if (current == null || now - current.windowStartMs() >= WINDOW_MS) {
                        windowStart = now;
                        nextCount = 1;
                    } else {
                        windowStart = current.windowStartMs();
                        nextCount = current.count() + 1;
                    }
                    if (nextCount >= ERROR_THRESHOLD) {
                        thresholdCount.set(nextCount);
                        return null;
                    }
                    return new ErrorWindow(windowStart, nextCount);
                });

                if (thresholdCount.get() >= ERROR_THRESHOLD) {
                    publishAnomalyAlert(event, thresholdCount.get());
                }
            }
        } catch (RuntimeException e) {
            LOG.error("Error processing log event for service={}: {}",
                event.serviceId(), e.getMessage(), e);
            throw e;
        }
    }

    private boolean isErrorLevel(String level) {
        return "ERROR".equals(level) || "FATAL".equals(level) || "WARN".equals(level);
    }

    private boolean containsErrorPattern(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        return ERROR_PATTERNS.stream()
            .anyMatch(pattern -> pattern.matcher(message).find());
    }

    private void publishAnomalyAlert(TelemetryEvent event, int errorCount) {
        AnomalyAlert.BaselineStats stats = new AnomalyAlert.BaselineStats(
            0, 0, 0, 0
        );

        AnomalyAlert alert = new AnomalyAlert(
            java.util.UUID.randomUUID(),
            event.serviceId(),
            Severity.HIGH,
            "error_rate",
            errorCount,
            stats,
            "LOG_PATTERN",
            0.75,
            Instant.now(),
            event.traceId(),
            List.of(event.serviceId())
        );

        LOG.info("Log-based anomaly detected: service={}, errorCount={}", event.serviceId(), errorCount);
        alertProducer.publishAlert(alert);
    }

    /**
     * Returns a snapshot of the current error counts per service.
     *
     * @return map of service ID to current error count in the active window
     */
    public Map<String, Integer> getCurrentErrorCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        errorCounts.forEach((serviceId, window) -> counts.put(serviceId, window.count()));
        return counts;
    }

    /**
     * Resets all tracked error counts.
     */
    public void resetErrorCounts() {
        errorCounts.clear();
    }

    private record ErrorWindow(long windowStartMs, int count) {
    }
}
