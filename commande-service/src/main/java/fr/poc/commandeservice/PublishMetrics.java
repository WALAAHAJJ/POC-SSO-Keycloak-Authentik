package fr.poc.commandeservice;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Mêmes métriques pour les deux brokers : durée jusqu'à la confirmation, avec succès ou échec. */
@Component
public class PublishMetrics {

    private final MeterRegistry registry;

    public PublishMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void record(String broker, long startNanos, boolean ok) {
        Timer.builder("poc.messaging.publish")
                .tag("broker", broker)
                .tag("result", ok ? "ok" : "ko")
                .register(registry)
                .record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }
}
