package fr.poc.bench;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.DoubleAdder;

/** Mini exposition Prometheus sur http://localhost:9400/metrics, sans bibliothèque. */
final class Metrics implements AutoCloseable {

    private final Map<String, DoubleAdder> counters = new ConcurrentHashMap<>();
    private final Map<String, Double> gauges = new ConcurrentHashMap<>();
    private final HttpServer server;

    Metrics(int port) throws IOException {
        // toutes les interfaces : Prometheus, dans Docker, doit pouvoir atteindre ce port
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/metrics", exchange -> {
            StringBuilder out = new StringBuilder();
            counters.forEach((k, v) -> out.append(k).append(' ').append(v.sum()).append('\n'));
            gauges.forEach((k, v) -> out.append(k).append(' ').append(v).append('\n'));
            byte[] body = out.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
    }

    DoubleAdder counter(String name, String labels) {
        return counters.computeIfAbsent(name + "{" + labels + "}", k -> new DoubleAdder());
    }

    void gauge(String name, String labels, double value) {
        gauges.put(name + "{" + labels + "}", value);
    }

    /** Retire les jauges instantanées à la fin d'une mesure. */
    void clearGauges() {
        gauges.clear();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
