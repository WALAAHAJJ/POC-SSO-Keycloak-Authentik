package fr.poc.bench;

import java.util.ArrayList;
import java.util.List;

/** La campagne de comparaison. Modifie cette liste pour ajouter ou retirer des cas. */
final class Campaign {

    static List<Scenario> all() {
        List<Scenario> s = new ArrayList<>();

        // 1. Débit maximal selon la taille du message
        for (int size : new int[] {100, 1_024, 10_240, 102_400}) {
            s.add(Scenario.steady("debit-max-" + size + "o", size, 2, 3, 0));
        }
        // 2. Latence à débit imposé (c'est là qu'on compare les latences, pas à saturation)
        for (int rate : new int[] {500, 2_000, 5_000, 10_000}) {
            s.add(Scenario.steady("latence-" + rate + "msg-s", 1_024, 1, 3, rate));
        }
        // 3. Montée en charge des consommateurs
        for (int consumers : new int[] {1, 3, 6, 12}) {
            s.add(Scenario.steady("scaling-" + consumers + "conso", 1_024, 4, consumers, 0));
        }
        // 4. Fan-out : 3 applications reçoivent chacune tous les messages
        s.add(Scenario.steady("fanout-3abonnes", 1_024, 2, 3, 0).withGroups(3));
        // 5. Rattrapage : consommateurs arrêtés, puis relancés sur un stock de messages
        s.add(new Scenario("rattrapage-500k", Scenario.Mode.BACKLOG, 1_024, 2, 3, 0, 500_000, 1, false));
        // 6. Kafka avec fsync à chaque message, pour comparer à durabilité proche des quorum queues
        s.add(Scenario.steady("debit-max-1ko-fsync", 1_024, 2, 3, 0).withFsync());
        // 7. Coupure brutale du broker pendant un flux de 1000 msg/s
        s.add(new Scenario("coupure-broker", Scenario.Mode.OUTAGE, 1_024, 1, 3, 1_000, 0, 1, false));
        return s;
    }

    /** Version courte pour vérifier que tout fonctionne. */
    static List<Scenario> quick() {
        return List.of(
                Scenario.steady("debit-max-1ko", 1_024, 2, 3, 0),
                Scenario.steady("latence-1000msg-s", 1_024, 1, 3, 1_000),
                new Scenario("rattrapage-20k", Scenario.Mode.BACKLOG, 1_024, 2, 3, 0, 20_000, 1, false),
                new Scenario("coupure-broker", Scenario.Mode.OUTAGE, 1_024, 1, 3, 1_000, 0, 1, false));
    }

    private Campaign() {
    }
}
