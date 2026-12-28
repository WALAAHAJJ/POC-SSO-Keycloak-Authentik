package com.example.notificationservice;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** File quorum (répliquée et écrite sur disque) avec sa dead letter queue. */
@Configuration
@ConditionalOnProperty(name = "poc.messaging.broker", havingValue = "rabbitmq")
public class RabbitConfig {

    @Bean
    TopicExchange commandesExchange() {
        return new TopicExchange(RabbitTopology.EXCHANGE, true, false);
    }

    @Bean
    Queue notificationQueue() {
        // exchange "" = exchange par défaut, qui route vers la file portant le nom de la clé
        return QueueBuilder.durable(RabbitTopology.QUEUE)
                .quorum()
                .deadLetterExchange("")
                .deadLetterRoutingKey(RabbitTopology.DEAD_LETTER_QUEUE)
                .build();
    }

    @Bean
    Queue notificationDeadLetterQueue() {
        return QueueBuilder.durable(RabbitTopology.DEAD_LETTER_QUEUE).quorum().build();
    }

    @Bean
    Binding notificationBinding(Queue notificationQueue, TopicExchange commandesExchange) {
        return BindingBuilder.bind(notificationQueue).to(commandesExchange).with(RabbitTopology.ROUTING_KEY);
    }

    @Bean
    MessageConverter jsonMessageConverter() {
        return new JacksonJsonMessageConverter();
    }
}
