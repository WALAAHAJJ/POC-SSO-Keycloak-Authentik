package fr.poc.commandeservice;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Le producteur ne déclare que l'exchange : les files appartiennent aux consommateurs
 * (lancer notification-service au moins une fois avant de publier).
 */
@Configuration
@ConditionalOnProperty(name = "poc.messaging.broker", havingValue = "rabbitmq")
public class RabbitConfig {

    @Bean
    TopicExchange commandesExchange() {
        return new TopicExchange(RabbitTopology.EXCHANGE, true, false);
    }

    @Bean
    MessageConverter jsonMessageConverter() {
        return new JacksonJsonMessageConverter();
    }
}
