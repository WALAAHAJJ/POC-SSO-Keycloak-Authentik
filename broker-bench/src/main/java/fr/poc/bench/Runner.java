package fr.poc.bench;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.locks.LockSupport;

/** Exécute un scénario contre un broker et renvoie une ligne de résultats. */
final class Runner {

    /** En-tête du message : numéro (8 octets) + instant d'envoi en nanosecondes (8 octets). */
    private static final int HEADER = 16;

    private final Broker broker;
    private final Options options;
    private final Metrics metrics;

    Runner(Broker broker, Options options, Metrics metrics) {
        this.broker = broker;
        this.options = options;
        this.metrics = metrics;
    }

    private static final class State {
        final AtomicLong sequence = new AtomicLong();
        final AtomicLong confirmed = new AtomicLong();
        final AtomicLong failed = new AtomicLong();
        final AtomicLong received = new AtomicLong();
        final AtomicLong duplicates = new AtomicLong();
        final AtomicLong inWindowReceived = new AtomicLong();
        final AtomicLong inWindowConfirmed = new AtomicLong();
        final BitSet confirmedIds = new BitSet();
        final List<BitSet> receivedIds = new ArrayList<>();
        final Histogram latency = new Histogram();
        final Histogram confirmLatency = new Histogram();
        volatile long windowStart = Long.MAX_VALUE;
        volatile long windowEnd = Long.MAX_VALUE;
        volatile long lastReceive = System.nanoTime();
        // plus long trou entre deux confirmations = durée d'indisponibilité vue par le producteur
        long lastConfirm;
        long longestGap;
    }

    Map<String, String> run(Scenario s, int repetition) throws Exception {
        broker.reset(s);
        State state = new State();
        for (int g = 0; g < s.groups(); g++) {
            state.receivedIds.add(new BitSet());
        }
        String labels = "broker=\"" + options.brokerName + "\",scenario=\"" + s.name() + "\"";

        DoubleAdder sentTotal = metrics.counter("bench_messages_confirmed_total", labels);
        DoubleAdder failedTotal = metrics.counter("bench_messages_failed_total", labels);
        DoubleAdder receivedTotal = metrics.counter("bench_messages_consumed_total", labels);

        Broker.Delivery delivery = (group, payload) -> {
            long now = System.nanoTime();
            ByteBuffer buffer = ByteBuffer.wrap(payload);
            long id = buffer.getLong();
            long sentAt = buffer.getLong();
            state.lastReceive = now;
            BitSet seen = state.receivedIds.get(group);
            synchronized (seen) {
                if (seen.get((int) id)) {
                    state.duplicates.incrementAndGet();
                    return;
                }
                seen.set((int) id);
            }
            state.received.incrementAndGet();
            receivedTotal.add(1);
            if (now >= state.windowStart && now <= state.windowEnd) {
                state.inWindowReceived.incrementAndGet();
            }
            if (sentAt >= state.windowStart) {
                state.latency.record((now - sentAt) / 1_000);
            }
        };

        boolean backlog = s.mode() == Scenario.Mode.BACKLOG;
        int duration = s.mode() == Scenario.Mode.OUTAGE ? options.outageDuration : options.duration;
        Semaphore inFlight = new Semaphore(options.inFlight);
        AtomicBoolean stop = new AtomicBoolean();
        String cpu;
        String mem;
        double publishSeconds;
        double consumeSeconds;
        String restart = "";
        long duplicates;
        List<Broker.Publisher> publishers = new ArrayList<>();

        AutoCloseable consumers = backlog ? null : broker.consume(s, delivery);
        try (DockerStats stats = new DockerStats(options.container, metrics, labels)) {
            long start = System.nanoTime();
            if (!backlog) {
                state.windowStart = start + TimeUnit.SECONDS.toNanos(options.warmup);
                state.windowEnd = start + TimeUnit.SECONDS.toNanos(options.warmup + duration);
            } else {
                state.windowStart = start;
            }

            List<Thread> producers = new ArrayList<>();
            for (int p = 0; p < s.producers(); p++) {
                Broker.Publisher publisher = broker.publisher(s);
                publishers.add(publisher);
                Thread t = new Thread(() -> produce(s, state, publisher, inFlight, stop, sentTotal, failedTotal),
                        "producer-" + p);
                producers.add(t);
                t.start();
            }

            Thread outage = null;
            String[] restartSeconds = {""};
            if (s.mode() == Scenario.Mode.OUTAGE) {
                outage = new Thread(() -> restartSeconds[0] = cutBroker(state.windowStart), "outage");
                outage.start();
            }

            // suivi pendant le test : jauges Prometheus toutes les secondes
            while (System.nanoTime() < state.windowEnd && producers.stream().anyMatch(Thread::isAlive)) {
                Thread.sleep(1_000);
                publishGauges(state, labels);
            }
            stop.set(true);
            for (Thread t : producers) {
                t.join();
            }
            publishSeconds = (System.nanoTime() - start) / 1e9;
            if (outage != null) {
                outage.join();
                restart = restartSeconds[0];
            }
            // attend les dernières confirmations
            if (!inFlight.tryAcquire(options.inFlight, 40, TimeUnit.SECONDS)) {
                System.out.println("    ! des messages n'ont jamais été confirmés ni rejetés");
            }

            long consumeStart = System.nanoTime();
            if (backlog) {
                consumers = broker.consume(s, delivery);
                state.lastReceive = System.nanoTime();
            }
            // vidage : on attend tout ce qui a été confirmé, avec abandon après 15 s sans rien recevoir
            long expected = state.confirmed.get() * s.groups();
            while (state.received.get() < expected
                    && System.nanoTime() - state.lastReceive < TimeUnit.SECONDS.toNanos(15)) {
                Thread.sleep(20);
                publishGauges(state, labels);
            }
            consumeSeconds = (state.lastReceive - consumeStart) / 1e9;
            // figé avant la fermeture : fermer les consommateurs un à un redistribue les messages non acquittés
            duplicates = state.duplicates.get();
            cpu = stats.cpuAvg();
            mem = stats.memMaxMb();
        } finally {
            // seulement maintenant : fermer plus tôt ferait échouer les messages en attente de confirmation
            for (Broker.Publisher publisher : publishers) {
                publisher.close();
            }
            if (consumers != null) {
                consumers.close();
            }
            metrics.clearGauges();
        }

        // perdu = confirmé par le broker mais jamais reçu par un abonné
        long lost = 0;
        for (BitSet seen : state.receivedIds) {
            BitSet missing = (BitSet) state.confirmedIds.clone();
            missing.andNot(seen);
            lost += missing.cardinality();
        }

        double publishRate = backlog
                ? state.confirmed.get() / publishSeconds
                : state.inWindowConfirmed.get() / (double) duration;
        double consumeRate = backlog
                ? state.received.get() / Math.max(consumeSeconds, 0.001)
                : state.inWindowReceived.get() / (double) duration;

        Map<String, String> row = new LinkedHashMap<>();
        row.put("broker", options.brokerName);
        row.put("scenario", s.name());
        row.put("repetition", String.valueOf(repetition));
        row.put("publies_par_s", num(publishRate));
        row.put("consommes_par_s", num(consumeRate));
        row.put("mo_consommes_par_s", num(consumeRate * s.size() / 1_048_576));
        // en rattrapage, la "latence" ne mesurerait que l'attente dans le stock : on la laisse vide
        row.put("latence_p50_ms", backlog ? "" : num(state.latency.percentileMs(50)));
        row.put("latence_p95_ms", backlog ? "" : num(state.latency.percentileMs(95)));
        row.put("latence_p99_ms", backlog ? "" : num(state.latency.percentileMs(99)));
        row.put("latence_max_ms", backlog ? "" : num(state.latency.maxMs()));
        row.put("confirmation_p99_ms", num(state.confirmLatency.percentileMs(99)));
        row.put("confirmes", String.valueOf(state.confirmed.get()));
        row.put("echecs_envoi", String.valueOf(state.failed.get()));
        row.put("perdus", String.valueOf(lost));
        row.put("doublons", String.valueOf(duplicates));
        row.put("interruption_max_s", s.mode() == Scenario.Mode.OUTAGE ? num(state.longestGap / 1e9) : "");
        row.put("redemarrage_s", restart);
        row.put("cpu_broker_pct", cpu);
        row.put("memoire_broker_max_mo", mem);
        return row;
    }

    private void produce(Scenario s, State state, Broker.Publisher publisher, Semaphore inFlight,
                         AtomicBoolean stop, DoubleAdder sentTotal, DoubleAdder failedTotal) {
        byte[] template = new byte[Math.max(HEADER, s.size())];
        new Random(42).nextBytes(template);
        long interval = s.rate() == 0 ? 0 : TimeUnit.SECONDS.toNanos(1) * s.producers() / s.rate();
        long next = System.nanoTime();
        try {
            while (!stop.get() && System.nanoTime() < state.windowEnd) {
                if (interval > 0) {
                    while (System.nanoTime() < next && !stop.get()) {
                        LockSupport.parkNanos(Math.min(next - System.nanoTime(), 1_000_000));
                    }
                }
                if (!inFlight.tryAcquire(100, TimeUnit.MILLISECONDS)) {
                    continue;
                }
                long id = state.sequence.getAndIncrement();
                if (s.mode() == Scenario.Mode.BACKLOG && id >= s.messages()) {
                    inFlight.release();
                    break;
                }
                // à débit imposé, on date le message à l'heure PRÉVUE : un blocage du broker
                // apparaît ainsi dans la latence (pas d'« omission coordonnée »)
                long sentAt = interval > 0 ? next : System.nanoTime();
                next += interval;
                byte[] payload = template.clone();
                ByteBuffer.wrap(payload).putLong(id).putLong(sentAt);
                long published = System.nanoTime();
                publisher.publish(payload, ok -> {
                    long now = System.nanoTime();
                    if (ok) {
                        synchronized (state.confirmedIds) {
                            state.confirmedIds.set((int) id);
                            if (state.lastConfirm != 0) {
                                state.longestGap = Math.max(state.longestGap, now - state.lastConfirm);
                            }
                            state.lastConfirm = now;
                        }
                        state.confirmed.incrementAndGet();
                        sentTotal.add(1);
                        if (now >= state.windowStart && now <= state.windowEnd) {
                            state.inWindowConfirmed.incrementAndGet();
                        }
                        if (published >= state.windowStart) {
                            state.confirmLatency.record((now - published) / 1_000);
                        }
                    } else {
                        state.failed.incrementAndGet();
                        failedTotal.add(1);
                    }
                    inFlight.release();
                });
            }
        } catch (Exception e) {
            System.out.println("    ! producteur arrêté : " + e);
        }
    }

    /** Tue le broker 10 s après la fin de la chauffe, le laisse 15 s à terre, puis le relance. */
    private String cutBroker(long windowStart) {
        try {
            sleepUntil(windowStart + TimeUnit.SECONDS.toNanos(10));
            System.out.println("    >>> coupure : " + options.stopCommand);
            shell(options.stopCommand);
            Thread.sleep(15_000);
            System.out.println("    >>> relance : " + options.startCommand);
            long begin = System.nanoTime();
            shell(options.startCommand);
            waitUntilReady();
            return num((System.nanoTime() - begin) / 1e9);
        } catch (Exception e) {
            System.out.println("    ! coupure impossible : " + e.getMessage());
            return "";
        }
    }

    /** Répète la sonde jusqu'à ce que le broker réponde (90 s maximum). */
    private void waitUntilReady() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (true) {
            try {
                shell(options.readyCommand);
                return;
            } catch (IllegalStateException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(1_000);
            }
        }
    }

    private static void sleepUntil(long nanoTime) throws InterruptedException {
        long left = nanoTime - System.nanoTime();
        if (left > 0) {
            TimeUnit.NANOSECONDS.sleep(left);
        }
    }

    private static void shell(String command) throws Exception {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        Process p = new ProcessBuilder(windows ? "cmd" : "sh", windows ? "/c" : "-c", command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        if (!p.waitFor(120, TimeUnit.SECONDS) || p.exitValue() != 0) {
            throw new IllegalStateException("échec de la commande : " + command);
        }
    }

    private void publishGauges(State state, String labels) {
        for (double q : new double[] {50, 95, 99}) {
            metrics.gauge("bench_latency_seconds", labels + ",quantile=\"" + q / 100 + "\"",
                    state.latency.percentileMs(q) / 1000);
        }
        metrics.gauge("bench_backlog_messages", labels, Math.max(0, state.confirmed.get() - state.received.get()));
    }

    static String num(double value) {
        return String.valueOf(Math.round(value * 100) / 100.0);
    }
}
