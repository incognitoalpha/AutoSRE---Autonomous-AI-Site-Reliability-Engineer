package com.autosre.recommendation.config;

import com.autosre.recommendation.model.RemediationPlanMessage;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Configures Kafka consumers for remediation plan messages.
 * Deserializes directly into {@link RemediationPlanMessage} without relying on
 * producer type headers, keeping the cross-service contract explicit.
 *
 * <p>Bounded context: {@code recommendation-service}</p>
 */
@Configuration
public class KafkaConsumerConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:29092}")
    private String bootstrapServers;

    @Value("${autosre.kafka.consumer-groups.recommendation-service:recommendation-service-group}")
    private String groupId;

    /**
     * Consumer factory for remediation plan messages.
     *
     * @return configured consumer factory
     */
    @Bean
    public ConsumerFactory<String, RemediationPlanMessage> remediationPlanConsumerFactory() {
        JsonDeserializer<RemediationPlanMessage> deserializer =
                new JsonDeserializer<>(RemediationPlanMessage.class, false);
        deserializer.addTrustedPackages("com.autosre.recommendation.model");

        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        return new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), deserializer);
    }

    /**
     * Listener container factory for remediation plan consumers.
     *
     * @return configured listener container factory
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, RemediationPlanMessage>
            remediationPlanListenerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, RemediationPlanMessage> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(remediationPlanConsumerFactory());
        factory.setConcurrency(3);
        factory.setCommonErrorHandler(new DefaultErrorHandler(new FixedBackOff(1000L, 3)));
        return factory;
    }
}
