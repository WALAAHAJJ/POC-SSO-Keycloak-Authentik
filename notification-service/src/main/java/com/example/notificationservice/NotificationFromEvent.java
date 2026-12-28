package com.example.notificationservice;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Traitement commun aux listeners Kafka et RabbitMQ, avec la mesure de bout en bout. */
@Component
public class NotificationFromEvent {

    private static final Logger log = LoggerFactory.getLogger(NotificationFromEvent.class);

    private final NotificationRepository repository;
    private final MeterRegistry registry;

    public NotificationFromEvent(NotificationRepository repository, MeterRegistry registry) {
        this.repository = repository;
        this.registry = registry;
    }

    public void handle(String broker, CommandeEvent event) {
        boolean paye = "PAYEE".equals(event.status());
        String subject = paye ? "Commande confirmée" : "Paiement refusé";
        String message = "Commande n°%d : %s x%d (%s)".formatted(
                event.commandeId(), event.productName(), event.quantity(), event.status());

        log.info("Événement {} reçu -> notification pour {} : [{}] {}",
                broker, event.customerEmail(), subject, message);
        repository.save(new Notification(null, event.customerEmail(), subject, message, Instant.now()));

        Timer.builder("poc.messaging.e2e")
                .tag("broker", broker)
                .register(registry)
                .record(Duration.between(event.occurredAt(), Instant.now()));
    }
}
