package fr.poc.bench;

import java.util.HashMap;
import java.util.Map;

/** Options de la ligne de commande, toutes au format --nom=valeur. */
final class Options {

    private final Map<String, String> values = new HashMap<>();

    String brokerName;
    String container;
    String stopCommand;
    String startCommand;
    String readyCommand;
    int duration;
    int warmup;
    int outageDuration;
    int inFlight;

    Options(String[] args) {
        for (String arg : args) {
            if (arg.startsWith("--")) {
                String[] kv = arg.substring(2).split("=", 2);
                values.put(kv[0], kv.length > 1 ? kv[1] : "true");
            }
        }
        duration = Integer.parseInt(get("duree", "30"));
        warmup = Integer.parseInt(get("chauffe", "10"));
        outageDuration = Integer.parseInt(get("duree-coupure", "60"));
        inFlight = Integer.parseInt(get("en-vol", "1000"));
    }

    String get(String name, String fallback) {
        return values.getOrDefault(name, fallback);
    }

    /** Réglages propres au broker testé (conteneurs des fichiers compose du dépôt). */
    void use(String name) {
        brokerName = name;
        container = get("conteneur", "poc-" + name);
        stopCommand = get("cmd-stop", "docker kill " + container);
        startCommand = get("cmd-start", "docker start " + container);
        // commandes sans guillemets ni "sh -c" : identiques sous Windows, macOS et Linux
        readyCommand = get("cmd-pret", "docker exec " + container + (name.equals("kafka")
                ? " /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list"
                : " rabbitmq-diagnostics -q check_port_connectivity"));
    }
}
