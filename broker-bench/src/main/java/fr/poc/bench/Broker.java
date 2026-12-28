package fr.poc.bench;

import java.util.function.Consumer;

/** Tout ce que le banc de test demande à un broker. Une implémentation par broker. */
interface Broker extends AutoCloseable {

    /** Supprime puis recrée le topic ou les files : chaque mesure part de zéro. */
    void reset(Scenario s) throws Exception;

    Publisher publisher(Scenario s) throws Exception;

    /** Démarre {@code s.consumers()} consommateurs pour chacun des {@code s.groups()} abonnés. */
    AutoCloseable consume(Scenario s, Delivery delivery) throws Exception;

    @Override
    void close() throws Exception;

    interface Publisher extends AutoCloseable {
        /**
         * Envoi asynchrone. {@code done} est appelé exactement une fois : true si le broker a confirmé
         * l'écriture, false sinon. Ne doit pas lever d'exception. Utilisé par un seul thread.
         */
        void publish(byte[] payload, Consumer<Boolean> done);
    }

    interface Delivery {
        void onMessage(int group, byte[] payload);
    }
}
