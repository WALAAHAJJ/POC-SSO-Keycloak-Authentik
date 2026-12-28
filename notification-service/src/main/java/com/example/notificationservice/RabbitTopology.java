package com.example.notificationservice;

/** Noms RabbitMQ consommés par ce service. */
public final class RabbitTopology {

    public static final String EXCHANGE = "commandes.exchange";
    public static final String QUEUE = "notification.commandes";
    public static final String DEAD_LETTER_QUEUE = QUEUE + ".dlq";
    public static final String ROUTING_KEY = "commande.traitee";

    private RabbitTopology() {
    }
}
