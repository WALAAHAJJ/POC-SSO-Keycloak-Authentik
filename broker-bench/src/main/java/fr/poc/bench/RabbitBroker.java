package fr.poc.bench;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConfirmListener;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DefaultConsumer;
import com.rabbitmq.client.Envelope;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.Consumer;

/**
 * Files durables, messages persistants, confirmations du broker (publisher confirms) et ack manuel.
 * La reconnexion est gérée ici (et non par la récupération automatique du client) pour savoir
 * précisément quels messages n'ont jamais été confirmés.
 */
final class RabbitBroker implements Broker {

    private static final String EXCHANGE = "bench.fanout";
    private static final int PREFETCH = 500;
    private static final int ACK_EVERY = 50;
    private static final int MAX_QUEUES = 8;

    private final ConnectionFactory factory = new ConnectionFactory();
    private final String queueType;

    RabbitBroker(String uri, String queueType) throws Exception {
        factory.setUri(uri);
        factory.setAutomaticRecoveryEnabled(false);
        factory.setConnectionTimeout(3_000);
        this.queueType = queueType;
    }

    private static String queue(int group) {
        return "bench.q" + group;
    }

    @Override
    public void reset(Scenario s) throws Exception {
        try (Connection connection = factory.newConnection(); Channel channel = connection.createChannel()) {
            for (int g = 0; g < MAX_QUEUES; g++) {
                channel.queueDelete(queue(g));
            }
            channel.exchangeDeclare(EXCHANGE, "fanout", true);
            for (int g = 0; g < s.groups(); g++) {
                channel.queueDeclare(queue(g), true, false, false, Map.of("x-queue-type", queueType));
                channel.queueBind(queue(g), EXCHANGE, "");
            }
        }
    }

    @Override
    public Publisher publisher(Scenario s) throws Exception {
        return new RabbitPublisher();
    }

    private final class RabbitPublisher implements Publisher {

        private Connection connection;
        private Channel channel;
        private ConcurrentNavigableMap<Long, Consumer<Boolean>> pending = new ConcurrentSkipListMap<>();

        private void connect() throws Exception {
            connection = factory.newConnection("bench-publisher");
            channel = connection.createChannel();
            channel.confirmSelect();
            ConcurrentNavigableMap<Long, Consumer<Boolean>> mine = new ConcurrentSkipListMap<>();
            pending = mine;
            channel.addConfirmListener(new ConfirmListener() {
                @Override
                public void handleAck(long tag, boolean multiple) {
                    complete(mine, tag, multiple, true);
                }

                @Override
                public void handleNack(long tag, boolean multiple) {
                    complete(mine, tag, multiple, false);
                }
            });
            // Connexion perdue : ce qui n'a pas été confirmé est compté en échec
            channel.addShutdownListener(cause -> complete(mine, Long.MAX_VALUE, true, false));
        }

        private void complete(ConcurrentNavigableMap<Long, Consumer<Boolean>> map,
                              long tag, boolean multiple, boolean ok) {
            if (!multiple) {
                Consumer<Boolean> done = map.remove(tag);
                if (done != null) {
                    done.accept(ok);
                }
                return;
            }
            var entry = map.firstEntry();
            while (entry != null && entry.getKey() <= tag) {
                Consumer<Boolean> done = map.remove(entry.getKey());
                if (done != null) {
                    done.accept(ok);
                }
                entry = map.firstEntry();
            }
        }

        @Override
        public void publish(byte[] payload, Consumer<Boolean> done) {
            long tag = -1;
            try {
                if (channel == null || !channel.isOpen()) {
                    closeQuietly(connection);
                    connect();
                }
                tag = channel.getNextPublishSeqNo();
                pending.put(tag, done);
                channel.basicPublish(EXCHANGE, "", new AMQP.BasicProperties.Builder().deliveryMode(2).build(), payload);
            } catch (Exception e) {
                // si le message n'est plus dans "pending", done a déjà été appelé
                if (tag < 0 || pending.remove(tag) != null) {
                    done.accept(false);
                }
                sleep(100);
            }
        }

        @Override
        public void close() {
            closeQuietly(connection);
        }
    }

    @Override
    public AutoCloseable consume(Scenario s, Delivery delivery) throws Exception {
        List<Worker> workers = new ArrayList<>();
        for (int g = 0; g < s.groups(); g++) {
            for (int c = 0; c < s.consumers(); c++) {
                Worker worker = new Worker(g, delivery);
                worker.connect();
                workers.add(worker);
            }
        }
        boolean[] stop = {false};
        Thread supervisor = new Thread(() -> {
            while (!stop[0]) {
                for (Worker w : workers) {
                    if (!w.alive()) {
                        try {
                            w.connect();
                        } catch (Exception e) {
                            // broker pas encore revenu
                        }
                    }
                }
                sleep(500);
            }
        }, "rabbit-supervisor");
        supervisor.start();
        return () -> {
            stop[0] = true;
            supervisor.join();
            workers.forEach(w -> closeQuietly(w.connection));
        };
    }

    private final class Worker {
        private final int group;
        private final Delivery delivery;
        private Connection connection;
        private Channel channel;

        Worker(int group, Delivery delivery) {
            this.group = group;
            this.delivery = delivery;
        }

        boolean alive() {
            return channel != null && channel.isOpen();
        }

        void connect() throws Exception {
            closeQuietly(connection);
            connection = factory.newConnection("bench-consumer");
            Channel ch = connection.createChannel();
            ch.basicQos(PREFETCH);
            ch.basicConsume(queue(group), false, new DefaultConsumer(ch) {
                private int unacked;

                @Override
                public void handleDelivery(String tag, Envelope envelope,
                                           AMQP.BasicProperties properties, byte[] body) throws IOException {
                    delivery.onMessage(group, body);
                    if (++unacked >= ACK_EVERY) {
                        getChannel().basicAck(envelope.getDeliveryTag(), true);
                        unacked = 0;
                    }
                }
            });
            channel = ch;
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection != null) {
            try {
                connection.abort(2_000);
            } catch (RuntimeException ignored) {
                // déjà fermée
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
    }
}
