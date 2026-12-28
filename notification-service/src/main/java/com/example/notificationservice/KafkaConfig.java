package com.example.notificationservice;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;
import org.springframework.util.backoff.FixedBackOff;

import java.util.Map;

/** Topic consommé, et dead letter topic pour les messages en échec après 3 essais. */
@Configuration
@ConditionalOnProperty(name = "poc.messaging.broker", havingValue = "kafka")
public class KafkaConfig {

    private static final String DLT = KafkaTopics.COMMANDE_EVENTS + ".dlt";

    @Bean
    NewTopic commandeEventsTopic() {
        return TopicBuilder.name(KafkaTopics.COMMANDE_EVENTS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic commandeEventsDeadLetterTopic() {
        return TopicBuilder.name(DLT).partitions(3).replicas(1).build();
    }

    @Bean
    CommonErrorHandler kafkaErrorHandler(@Value("${spring.kafka.bootstrap-servers}") String bootstrap) {
        // byte[] : message illisible (erreur de désérialisation) ; CommandeEvent : échec du traitement
        var serializer = new DelegatingByTypeSerializer(Map.of(
                byte[].class, new ByteArraySerializer(),
                CommandeEvent.class, new JacksonJsonSerializer<CommandeEvent>()));
        var template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<String, Object>(
                Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap),
                new StringSerializer(), serializer));
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, error) -> new TopicPartition(DLT, record.partition()));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1_000L, 2L));
    }
}
