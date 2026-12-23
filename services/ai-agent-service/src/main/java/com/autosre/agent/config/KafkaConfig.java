package com.autosre.agent.config;

import java.util.HashMap;
import java.util.Map;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.util.backoff.FixedBackOff;

import com.autosre.agent.model.RemediationPlanMessage;
import com.autosre.common.model.AnomalyAlert;

/**
 * Kafka configuration for AI agent service.
 * Consumes AnomalyAlert events with JSON deserialization.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Configuration
public class KafkaConfig {

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Value("${autosre.kafka.consumer-groups.agent-service}")
    private String agentGroupId;

    @Value("${autosre.kafka.error-handler.retries:3}")
    private int maxRetries;

    @Value("${autosre.kafka.error-handler.backoff-ms:1000}")
    private long backOffMs;

    @Value("${autosre.kafka.topics.plans:autosre.remediation.plans}")
    private String plansTopic;

    /**
     * Custom JSON deserializer for AnomalyAlert.
     * Handles the composite nature of the record including the nested BaselineStats.
     *
     * @return configured JSON deserializer
     */
    @Bean
    public JsonDeserializer<AnomalyAlert> anomalyAlertDeserializer() {
        JsonDeserializer<AnomalyAlert> deserializer = new JsonDeserializer<>(AnomalyAlert.class);
        deserializer.setRemoveTypeHeaders(false);
        deserializer.addTrustedPackages(
                "com.autosre.anomaly.model",
                "com.autosre.common.model"
        );
        deserializer.setUseTypeMapperForKey(true);
        return deserializer;
    }

    /**
     * Consumer factory for AnomalyAlert events.
     *
     * @return the configured consumer factory
     */
    @Bean
    public ConsumerFactory<String, AnomalyAlert> anomalyAlertConsumerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, agentGroupId);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        return new DefaultKafkaConsumerFactory<>(
                props,
                new StringDeserializer(),
                anomalyAlertDeserializer()
        );
    }

    /**
     * Kafka listener container factory for AnomalyAlert consumers.
     *
     * @return the configured listener container factory
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, AnomalyAlert> anomalyAlertListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, AnomalyAlert> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(anomalyAlertConsumerFactory());
        factory.setConcurrency(3);
        factory.setCommonErrorHandler(errorHandler());
        return factory;
    }

    /**
     * Producer factory for remediation plan messages published to
     * recommendation-service. Type headers are disabled so the consumer
     * deserializes using its explicit target message type.
     *
     * @return configured producer factory
     */
    @Bean
    public ProducerFactory<String, RemediationPlanMessage> remediationPlanProducerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class);
        props.put(JsonSerializer.ADD_TYPE_INFO_HEADERS, false);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.RETRIES_CONFIG, 3);
        return new DefaultKafkaProducerFactory<>(props);
    }

    /**
     * Kafka template for publishing remediation plans.
     *
     * @param producerFactory the remediation plan producer factory
     * @return configured Kafka template
     */
    @Bean
    public KafkaTemplate<String, RemediationPlanMessage> remediationPlanKafkaTemplate(
            ProducerFactory<String, RemediationPlanMessage> producerFactory) {
        return new KafkaTemplate<>(producerFactory);
    }

    /**
     * Declares the remediation plans topic for local broker auto-creation.
     *
     * @return topic definition for remediation plans
     */
    @Bean
    public NewTopic remediationPlansTopic() {
        return TopicBuilder.name(plansTopic)
                .partitions(3)
                .replicas(1)
                .build();
    }

    private CommonErrorHandler errorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(backOffMs, maxRetries));
    }
}
