package fr.poc.commandeservice;

/** Noms RabbitMQ utilisés par ce service. */
public final class RabbitTopology {

    public static final String EXCHANGE = "commandes.exchange";
    public static final String ROUTING_KEY = "commande.traitee";

    private RabbitTopology() {
    }
}
