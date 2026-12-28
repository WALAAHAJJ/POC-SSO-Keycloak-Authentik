package fr.poc.bench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Commandes :
 *   rapide   --broker=kafka|rabbitmq   vérification de quelques minutes
 *   campagne --broker=kafka|rabbitmq   campagne complète
 *   rapport                            régénère RAPPORT.md à partir de resultats.csv
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        String command = args.length > 0 ? args[0] : "";
        Options options = new Options(args);
        Path directory = Path.of(options.get("sortie", "resultats"));
        Files.createDirectories(directory);
        Path csv = directory.resolve("resultats.csv");
        Path markdown = directory.resolve("RAPPORT.md");

        if (command.equals("rapport")) {
            Report.write(csv, markdown);
            System.out.println("Rapport : " + markdown);
            return;
        }
        String name = options.get("broker", "");
        if (!List.of("rapide", "campagne").contains(command) || !List.of("kafka", "rabbitmq").contains(name)) {
            System.out.println("Usage : rapide|campagne --broker=kafka|rabbitmq [--repetitions=3] [--duree=30] "
                    + "[--chauffe=10] [--filtre=latence] [--sortie=resultats] | rapport");
            System.exit(2);
        }
        options.use(name);

        String filter = options.get("filtre", "");
        List<Scenario> scenarios = (command.equals("rapide") ? Campaign.quick() : Campaign.all()).stream()
                .filter(s -> s.name().contains(filter))
                // le cas fsync ne concerne que Kafka : les quorum queues font déjà un fsync
                .filter(s -> !(s.fsync() && name.equals("rabbitmq")))
                .toList();
        int repetitions = Integer.parseInt(options.get("repetitions", command.equals("rapide") ? "1" : "3"));

        try (Metrics metrics = new Metrics(Integer.parseInt(options.get("port-metriques", "9400")));
             Broker broker = name.equals("kafka")
                     ? new KafkaBroker(options.get("kafka", "localhost:9092"))
                     : new RabbitBroker(options.get("rabbitmq", "amqp://poc:poc@localhost:5672"),
                             options.get("type-file", "quorum"))) {
            Runner runner = new Runner(broker, options, metrics);
            for (Scenario scenario : scenarios) {
                for (int r = 1; r <= repetitions; r++) {
                    System.out.printf("%n=== %s | %s | %d/%d%n", name, scenario.name(), r, repetitions);
                    Map<String, String> row = runner.run(scenario, r);
                    System.out.printf("    %s msg/s consommés | p50 %s ms | p99 %s ms | échecs %s | perdus %s | doublons %s%n",
                            row.get("consommes_par_s"), row.get("latence_p50_ms"), row.get("latence_p99_ms"),
                            row.get("echecs_envoi"), row.get("perdus"), row.get("doublons"));
                    Report.append(csv, row);
                    Thread.sleep(3_000); // laisse le broker souffler entre deux mesures
                }
            }
        }
        Report.write(csv, markdown);
        System.out.println("\nRésultats : " + csv + "\nRapport   : " + markdown);
    }
}
