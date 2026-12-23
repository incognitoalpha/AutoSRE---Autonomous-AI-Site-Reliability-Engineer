package com.autosre.anomaly.detector;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import static com.autosre.common.model.AnomalyAlert.BaselineStats;

import com.autosre.common.model.AnomalyAlert;
import com.autosre.anomaly.model.TelemetryEvent;
import com.autosre.common.model.Severity;

/**
 * ML-based anomaly detector using Isolation Forest model via ONNX Runtime.
 * This detector runs inference on a pre-trained Isolation Forest model
 * to identify anomalies that statistical methods might miss.
 *
 * <p>Bounded context: {@code anomaly-detection-service}</p>
 *
 * <p>Enable via: {@code autosre.detection.onnx.model-enabled=true} and place
 * {@code isolation_forest.onnx} on the classpath or configure the path via
 * {@code autosre.detection.onnx.model-path}.</p>
 *
 * <p>The model is expected to consume a single input tensor of shape
 * {@code [1, 9]} containing the extracted event/baseline features and produce
 * an anomaly score (or anomaly label where {@code -1} indicates an anomaly).</p>
 */
@Component
@ConfigurationProperties(prefix = "autosre.detection.onnx")
public class OnnxIsolationForestDetector implements AnomalyDetector {

    private static final Logger LOG = LoggerFactory.getLogger(OnnxIsolationForestDetector.class);
    private static final String DETECTOR_TYPE = "ONNX";
    private static final float THRESHOLD = 0.7f;
    private static final int FEATURE_COUNT = 9;
    private static final String CLASSPATH_PREFIX = "classpath:";

    @Value("${autosre.detection.onnx.model-enabled:false}")
    private boolean modelEnabled;

    @Value("${autosre.detection.onnx.model-path:classpath:isolation_forest.onnx}")
    private String modelPath;

    private boolean modelAvailable = false;
    private OrtEnvironment environment;
    private OrtSession session;
    private String inputName;

    /**
     * Creates a detector. The model is loaded in {@link #init()}.
     */
    public OnnxIsolationForestDetector() {
        LOG.info("ONNX Isolation Forest detector initialized. "
                + "Set autosre.detection.onnx.model-enabled=true and provide isolation_forest.onnx to enable.");
    }

    /**
     * Loads the configured ONNX model if the detector is enabled.
     * Failures are logged and leave the detector disabled rather than crashing startup.
     */
    @jakarta.annotation.PostConstruct
    public void init() {
        if (modelEnabled) {
            try {
                loadModel();
            } catch (Exception e) {
                LOG.warn("Failed to load ONNX model from {}: {}. ML detection disabled.",
                        modelPath, e.getMessage());
                closeSession();
                modelAvailable = false;
            }
        } else {
            LOG.info("ONNX model not enabled. Set autosre.detection.onnx.model-enabled=true to activate.");
        }
    }

    /**
     * Closes the ONNX session when the application shuts down.
     */
    @PreDestroy
    public void destroy() {
        closeSession();
        modelAvailable = false;
    }

    private void closeSession() {
        if (session != null) {
            try {
                session.close();
            } catch (Exception e) {
                LOG.warn("Error closing ONNX session: {}", e.getMessage());
            }
            session = null;
        }
        inputName = null;
    }

    private void loadModel() throws IOException, OrtException {
        if (modelPath == null || modelPath.isBlank()) {
            throw new IOException("ONNX model path is not configured");
        }
        byte[] modelBytes = readModelBytes(modelPath);
        if (modelBytes.length == 0) {
            throw new IOException("ONNX model file is empty: " + modelPath);
        }

        environment = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        try {
            session = environment.createSession(modelBytes, options);
        } finally {
            options.close();
        }

        Map<String, NodeInfo> inputInfo = session.getInputInfo();
        if (inputInfo.isEmpty()) {
            throw new IOException("ONNX model has no inputs: " + modelPath);
        }
        inputName = inputInfo.keySet().iterator().next();
        if (session.getOutputNames().isEmpty()) {
            throw new IOException("ONNX model has no outputs: " + modelPath);
        }
        modelAvailable = true;
        LOG.info("ONNX model loaded from {} ({} bytes). Input: {}, ML-based detection enabled.",
                modelPath, modelBytes.length, inputName);
    }

    private byte[] readModelBytes(String path) throws IOException {
        if (path.startsWith(CLASSPATH_PREFIX)) {
            String resource = path.substring(CLASSPATH_PREFIX.length());
            if (resource.startsWith("/")) {
                resource = resource.substring(1);
            }
            ClassLoader classLoader = getClass().getClassLoader();
            try (InputStream stream = classLoader.getResourceAsStream(resource)) {
                if (stream == null) {
                    throw new IOException("ONNX model not found on classpath: " + resource);
                }
                return stream.readAllBytes();
            }
        }
        Path file = Path.of(path);
        if (!Files.isRegularFile(file)) {
            throw new IOException("ONNX model file not found: " + path);
        }
        return Files.readAllBytes(file);
    }

    @Override
    public String getDetectorType() {
        return DETECTOR_TYPE;
    }

    @Override
    public int getMinBaselineSize() {
        return 50;
    }

    @Override
    public double getThreshold() {
        return THRESHOLD;
    }

    @Override
    public boolean supports(String metricName) {
        return modelAvailable;
    }

    @Override
    public Optional<AnomalyAlert> detect(TelemetryEvent event, List<Double> baseline) {
        if (!modelAvailable) {
            return Optional.empty();
        }

        if (event == null) {
            throw new IllegalArgumentException("TelemetryEvent must not be null");
        }

        if (baseline == null || baseline.size() < getMinBaselineSize()) {
            LOG.debug("Insufficient baseline for ONNX detection: {} < {}",
                baseline != null ? baseline.size() : 0, getMinBaselineSize());
            return Optional.empty();
        }

        try {
            float anomalyScore = runOnnxInference(event, baseline);

            LOG.debug("ONNX inference: service={}, metric={}, score={}, threshold={}",
                event.serviceId(), event.metricName(), anomalyScore, getThreshold());

            if (anomalyScore > getThreshold()) {
                double mean = baseline.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                double stdDev = calculateStdDev(baseline, mean);
                double median = calculateMedian(baseline);

                BaselineStats stats = new BaselineStats(mean, stdDev, median, 0);
                Severity severity = determineSeverity(anomalyScore);

                AnomalyAlert alert = new AnomalyAlert(
                    java.util.UUID.randomUUID(),
                    event.serviceId(),
                    severity,
                    event.metricName(),
                    event.value(),
                    stats,
                    DETECTOR_TYPE,
                    anomalyScore,
                    java.time.Instant.now(),
                    event.traceId(),
                    List.of(event.serviceId())
                );

                LOG.info("Anomaly detected via ONNX Isolation Forest: service={}, metric={}, score={}",
                    event.serviceId(), event.metricName(), anomalyScore);
                return Optional.of(alert);
            }

        } catch (Exception e) {
            LOG.error("ONNX inference failed for service={}: {}", event.serviceId(), e.getMessage(), e);
        }

        return Optional.empty();
    }

    private float runOnnxInference(TelemetryEvent event, List<Double> baseline) throws OrtException {
        if (session == null || environment == null || inputName == null) {
            throw new IllegalStateException("ONNX model session is not initialized");
        }
        float[] features = extractFeatures(event, baseline);
        if (features.length != FEATURE_COUNT) {
            throw new IllegalStateException("Expected " + FEATURE_COUNT + " features but got " + features.length);
        }

        try (OnnxTensor input = OnnxTensor.createTensor(environment, new float[][] { features });
             OrtSession.Result result = session.run(Map.of(inputName, input))) {
            OnnxValueReader reader = new OnnxValueReader();
            OnnxValue value = result.get(0);
            if (value == null) {
                throw new IllegalStateException("ONNX model returned no outputs");
            }
            Object output = value.getValue();
            float rawScore = reader.readFirstFloat(output);
            return interpretScore(rawScore);
        }
    }

    private float interpretScore(float raw) {
        if (raw == -1.0f) {
            return 1.0f;
        }
        if (raw == 1.0f && Float.isFinite(raw)) {
            return 0.0f;
        }
        float score;
        if (raw < 0.0f) {
            score = (float) (1.0 / (1.0 + Math.exp(raw * 5.0)));
        } else {
            score = raw;
        }
        if (Float.isNaN(score)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, score));
    }

    private float[] extractFeatures(TelemetryEvent event, List<Double> baseline) {
        double mean = baseline.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double stdDev = calculateStdDev(baseline, mean);
        double zScore = stdDev > 0 ? (event.value() - mean) / stdDev : 0;
        double median = calculateMedian(baseline);
        double mad = calculateMad(baseline, median);
        double trend = calculateTrend(baseline);
        double volatility = stdDev / (mean > 0 ? mean : 1);

        return new float[] {
            (float) event.value(),
            (float) mean,
            (float) stdDev,
            (float) zScore,
            (float) median,
            (float) mad,
            (float) trend,
            (float) volatility,
            (float) baseline.size()
        };
    }

    private double calculateMedian(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compareTo);
        int size = sorted.size();
        if (size % 2 == 0) {
            return (sorted.get(size / 2 - 1) + sorted.get(size / 2)) / 2.0;
        }
        return sorted.get(size / 2);
    }

    private double calculateMad(List<Double> values, double median) {
        List<Double> deviations = new ArrayList<>();
        for (Double value : values) {
            deviations.add(Math.abs(value - median));
        }
        return calculateMedian(deviations) * 1.4826;
    }

    private double calculateStdDev(List<Double> values, double mean) {
        double variance = values.stream()
            .mapToDouble(v -> Math.pow(v - mean, 2))
            .average()
            .orElse(0);
        return Math.sqrt(variance);
    }

    private double calculateTrend(List<Double> baseline) {
        if (baseline.size() < 10) {
            return 0;
        }
        int half = baseline.size() / 2;
        double recentAvg = baseline.subList(baseline.size() - half, baseline.size())
            .stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double olderAvg = baseline.subList(0, half)
            .stream().mapToDouble(Double::doubleValue).average().orElse(0);
        return recentAvg - olderAvg;
    }

    private Severity determineSeverity(double score) {
        if (score > 0.9) {
            return Severity.CRITICAL;
        } else if (score > 0.8) {
            return Severity.HIGH;
        } else {
            return Severity.MEDIUM;
        }
    }

    /**
     * Returns whether the ONNX model is loaded and available for inference.
     *
     * @return true if the model has been loaded successfully
     */
    public boolean isModelAvailable() {
        return modelAvailable;
    }

    /**
     * Returns whether ONNX detection is enabled by configuration.
     *
     * @return true if ONNX detection is enabled
     */
    public boolean isModelEnabled() {
        return modelEnabled;
    }

    /**
     * Returns the configured ONNX model path.
     *
     * @return the model path or classpath location
     */
    public String getModelPath() {
        return modelPath;
    }

    /**
     * Extracts the first numeric float value from the nested numeric arrays
     * commonly returned by ONNX Runtime for scalar/batched outputs.
     */
    private static final class OnnxValueReader {

        private float readFirstFloat(Object output) {
            if (output instanceof Number number) {
                return number.floatValue();
            }
            if (output instanceof float[] array && array.length > 0) {
                return array[0];
            }
            if (output instanceof double[] array && array.length > 0) {
                return (float) array[0];
            }
            if (output instanceof long[] array && array.length > 0) {
                return (float) array[0];
            }
            if (output instanceof Object[] array && array.length > 0) {
                return readFirstFloat(array[0]);
            }
            if (output instanceof float[][] array && array.length > 0 && array[0].length > 0) {
                return array[0][0];
            }
            if (output instanceof double[][] array && array.length > 0 && array[0].length > 0) {
                return (float) array[0][0];
            }
            if (output instanceof long[][] array && array.length > 0 && array[0].length > 0) {
                return (float) array[0][0];
            }
            throw new IllegalStateException("Unsupported ONNX output type: "
                + (output == null ? "null" : output.getClass().getName()));
        }
    }
}
