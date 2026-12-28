package com.example.notificationservice;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Consomme les événements de commande sur RabbitMQ (livraison "au moins une fois"). */
@Component
@ConditionalOnProperty(name = "poc.messaging.broker", havingValue = "rabbitmq")
public class RabbitCommandeEventListener {

    private final NotificationFromEvent handler;

    public RabbitCommandeEventListener(NotificationFromEvent handler) {
        this.handler = handler;
    }

    @RabbitListener(queues = RabbitTopology.QUEUE)
    public void onCommandeEvent(CommandeEvent event) {
        handler.handle("rabbitmq", event);
    }
}
