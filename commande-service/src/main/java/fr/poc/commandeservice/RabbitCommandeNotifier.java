package fr.poc.commandeservice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Publie l'événement sur un exchange RabbitMQ et suit la confirmation du broker (équivalent d'acks=all). */
@Component
@ConditionalOnProperty(name = "poc.messaging.broker", havingValue = "rabbitmq")
public class RabbitCommandeNotifier implements CommandeNotifier {

    private static final Logger log = LoggerFactory.getLogger(RabbitCommandeNotifier.class);

    private final RabbitTemplate rabbitTemplate;
    private final PublishMetrics metrics;

    public RabbitCommandeNotifier(RabbitTemplate rabbitTemplate, PublishMetrics metrics) {
        this.rabbitTemplate = rabbitTemplate;
        this.metrics = metrics;
    }

    @Override
    public void commandeTraitee(CommandeEvent event) {
        long start = System.nanoTime();
        CorrelationData correlation = new CorrelationData(String.valueOf(event.commandeId()));
        correlation.getFuture().whenComplete((confirm, error) -> {
            // "returned" non nul = aucune file liée : le message serait perdu malgré l'ack
            boolean ok = error == null && confirm.ack() && correlation.getReturned() == null;
            metrics.record("rabbitmq", start, ok);
            if (!ok) {
                log.warn("Événement commande {} non publié", event.commandeId());
            }
        });
        try {
            rabbitTemplate.convertAndSend(RabbitTopology.EXCHANGE, RabbitTopology.ROUTING_KEY, event, correlation);
        } catch (RuntimeException e) {
            // Ne doit pas empêcher la commande
            metrics.record("rabbitmq", start, false);
            log.warn("Événement commande {} non publié : {}", event.commandeId(), e.getMessage());
        }
    }
}
