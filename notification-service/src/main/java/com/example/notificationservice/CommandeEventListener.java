package com.example.notificationservice;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consomme les événements de commande sur Kafka. Livraison "au moins une fois" : en cas de rejeu,
 * une notification peut être enregistrée deux fois (acceptable pour ce POC, mais à connaître).
 */
@Component
@ConditionalOnProperty(name = "poc.messaging.broker", havingValue = "kafka")
public class CommandeEventListener {

    private final NotificationFromEvent handler;

    public CommandeEventListener(NotificationFromEvent handler) {
        this.handler = handler;
    }

    @KafkaListener(topics = KafkaTopics.COMMANDE_EVENTS)
    public void onCommandeEvent(CommandeEvent event) {
        handler.handle("kafka", event);
    }
}
