package fr.poc.bench;

/**
 * Un cas de test. Les mêmes valeurs sont appliquées à Kafka et à RabbitMQ.
 *
 * @param mode       STEADY (production et consommation en parallèle), BACKLOG (on remplit puis on vide)
 *                   ou OUTAGE (STEADY avec coupure brutale du broker au milieu)
 * @param rate       débit visé en messages/s, 0 = le plus vite possible
 * @param messages   nombre de messages du mode BACKLOG
 * @param groups     nombre d'applications abonnées : groupes Kafka ou files RabbitMQ (fan-out)
 * @param fsync      true = Kafka force l'écriture disque à chaque message (flush.messages=1)
 */
public record Scenario(String name, Mode mode, int size, int producers, int consumers,
                       int rate, int messages, int groups, boolean fsync) {

    public enum Mode { STEADY, BACKLOG, OUTAGE }

    static Scenario steady(String name, int size, int producers, int consumers, int rate) {
        return new Scenario(name, Mode.STEADY, size, producers, consumers, rate, 0, 1, false);
    }

    Scenario withGroups(int g) {
        return new Scenario(name, mode, size, producers, consumers, rate, messages, g, fsync);
    }

    Scenario withFsync() {
        return new Scenario(name, mode, size, producers, consumers, rate, messages, groups, true);
    }

    /** Nombre de partitions Kafka : au moins une par consommateur, sinon certains restent inactifs. */
    int partitions() {
        return Math.max(3, consumers);
    }
}
