package fr.poc.bench;

import java.nio.charset.StandardCharsets;

/** Échantillonne le CPU et la mémoire du conteneur du broker avec "docker stats". */
final class DockerStats implements AutoCloseable {

    private volatile boolean stop;
    private double cpuSum;
    private int samples;
    private double memMaxMb;
    private final Thread thread;

    DockerStats(String container, Metrics metrics, String labels) {
        thread = new Thread(() -> {
            while (!stop) {
                try {
                    Process p = new ProcessBuilder("docker", "stats", "--no-stream", "--format",
                            "{{.CPUPerc}};{{.MemUsage}}", container).redirectErrorStream(true).start();
                    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                    if (p.waitFor() == 0 && out.contains(";")) {
                        String[] parts = out.split(";");
                        double cpu = Double.parseDouble(parts[0].replace("%", ""));
                        double mem = toMb(parts[1].split("/")[0].trim());
                        synchronized (this) {
                            cpuSum += cpu;
                            samples++;
                            memMaxMb = Math.max(memMaxMb, mem);
                        }
                        metrics.gauge("bench_broker_cpu_percent", labels, cpu);
                        metrics.gauge("bench_broker_memory_bytes", labels, mem * 1024 * 1024);
                    }
                    Thread.sleep(1000);
                } catch (Exception e) {
                    return; // docker absent : les colonnes CPU / mémoire restent vides
                }
            }
        }, "docker-stats");
        thread.setDaemon(true);
        thread.start();
    }

    private static double toMb(String text) {
        double number = Double.parseDouble(text.replaceAll("[A-Za-z]", ""));
        if (text.endsWith("GiB")) {
            return number * 1024;
        }
        return text.endsWith("KiB") ? number / 1024 : number;
    }

    synchronized String cpuAvg() {
        return samples == 0 ? "" : String.valueOf(Math.round(cpuSum / samples));
    }

    synchronized String memMaxMb() {
        return samples == 0 ? "" : String.valueOf(Math.round(memMaxMb));
    }

    @Override
    public void close() throws InterruptedException {
        stop = true;
        thread.join(5_000);
    }
}
