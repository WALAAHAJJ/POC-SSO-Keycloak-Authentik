package fr.poc.bench;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** acks=all, producteur idempotent (défauts Kafka), commit automatique des offsets chaque seconde. */
final class KafkaBroker implements Broker {

    private final String bootstrap;
    private final Admin admin;
    private String topic;
    private String run;

    KafkaBroker(String bootstrap) {
        this.bootstrap = bootstrap;
        this.admin = Admin.create(Map.of("bootstrap.servers", bootstrap));
    }

    @Override
    public void reset(Scenario s) throws Exception {
        // Un nom unique par mesure évite d'attendre la suppression asynchrone de l'ancien topic
        for (String old : admin.listTopics().names().get()) {
            if (old.startsWith("bench-")) {
                admin.deleteTopics(List.of(old)).all().get();
            }
        }
        run = UUID.randomUUID().toString().substring(0, 8);
        topic = "bench-" + run;
        NewTopic newTopic = new NewTopic(topic, s.partitions(), (short) 1);
        if (s.fsync()) {
            newTopic.configs(Map.of("flush.messages", "1"));
        }
        try {
            admin.createTopics(List.of(newTopic)).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) {
                throw e;
            }
        }
    }

    @Override
    public Publisher publisher(Scenario s) {
        KafkaProducer<byte[], byte[]> producer = new KafkaProducer<>(Map.of(
                "bootstrap.servers", bootstrap,
                "acks", "all",
                "linger.ms", "5",
                "batch.size", "65536",
                "max.block.ms", "3000",
                "request.timeout.ms", "10000",
                "delivery.timeout.ms", "30000"),
                new ByteArraySerializer(), new ByteArraySerializer());
        return new Publisher() {
            @Override
            public void publish(byte[] payload, Consumer<Boolean> done) {
                try {
                    // Les erreurs immédiates passent aussi par le callback
                    producer.send(new ProducerRecord<>(topic, payload),
                            (metadata, error) -> done.accept(error == null));
                } catch (RuntimeException e) {
                    done.accept(false);
                }
            }

            @Override
            public void close() {
                producer.close(Duration.ofSeconds(10));
            }
        };
    }

    @Override
    public AutoCloseable consume(Scenario s, Delivery delivery) throws InterruptedException {
        List<Thread> threads = new ArrayList<>();
        List<KafkaConsumer<byte[], byte[]>> consumers = new ArrayList<>();
        CountDownLatch assigned = new CountDownLatch(s.consumers() * s.groups());
        Flag stop = new Flag();

        for (int g = 0; g < s.groups(); g++) {
            for (int c = 0; c < s.consumers(); c++) {
                int group = g;
                KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(Map.of(
                        "bootstrap.servers", bootstrap,
                        "group.id", "bench-" + run + "-" + group,
                        "auto.offset.reset", "earliest",
                        "enable.auto.commit", "true",
                        "auto.commit.interval.ms", "1000",
                        "max.poll.records", "500"),
                        new ByteArrayDeserializer(), new ByteArrayDeserializer());
                consumers.add(consumer);
                Thread t = new Thread(() -> {
                    boolean[] ready = {false};
                    try (consumer) {
                        consumer.subscribe(List.of(topic), new ConsumerRebalanceListener() {
                            @Override
                            public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
                            }

                            @Override
                            public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
                                if (!ready[0]) {
                                    ready[0] = true;
                                    assigned.countDown();
                                }
                            }
                        });
                        while (!stop.set) {
                            try {
                                for (ConsumerRecord<byte[], byte[]> record : consumer.poll(Duration.ofMillis(100))) {
                                    delivery.onMessage(group, record.value());
                                }
                            } catch (RuntimeException e) {
                                // broker coupé : le client se reconnecte seul au prochain poll
                                System.err.println("    consommateur Kafka : " + e.getMessage());
                            }
                        }
                    }
                }, "kafka-consumer-" + g + "-" + c);
                threads.add(t);
                t.start();
            }
        }
        if (!assigned.await(30, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Les consommateurs Kafka n'ont pas reçu leurs partitions en 30 s");
        }
        return () -> {
            stop.set = true;
            for (Thread t : threads) {
                t.join(15_000);
            }
        };
    }

    @Override
    public void close() {
        admin.close(Duration.ofSeconds(5));
    }

    private static final class Flag {
        volatile boolean set;
    }
}
