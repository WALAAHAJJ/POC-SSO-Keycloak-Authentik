#!/usr/bin/env python3
"""Scénario B : coupure du BROKER (Kafka).

Objectif : mesurer l'effet d'une panne de Kafka sur les commandes ET sur les événements.
Ce scénario met en évidence une limite connue du POC : les événements émis pendant la
panne ne sont PAS rejoués au retour de Kafka (pas d'outbox ni de réessai).

Déroulé :
  1. mesure l'état initial
  2. arrête le conteneur Kafka (docker compose stop kafka) - fait par le script
  3. envoie N commandes -> elles doivent répondre 201 (mais lentement : max.block.ms = 3 s)
  4. redémarre Kafka et attend qu'il soit « healthy » (le script le redémarre même en cas d'erreur)
  5. compare : combien d'événements ont réellement été publiés pendant la panne ?
  6. envoie une commande de contrôle pour vérifier que le système a repris

Pendant ce temps, observe le dashboard Grafana « POC Kafka » (brokers actifs, panneaux vides).

Usage :  python test-brokerMsg/scenario_b_coupure_broker.py [--count 10] [--interval 1]
"""
import argparse
import sys
import time

import broker_test_utils as k


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--count", type=int, default=10, help="nombre de commandes (défaut 10)")
    parser.add_argument("--interval", type=float, default=1.0, help="pause entre commandes en s (défaut 1)")
    parser.add_argument("--broker", choices=["kafka", "rabbitmq"], default="kafka")
    args = parser.parse_args()
    k.use_broker(args.broker)

    report = k.Report()
    if not k.preflight(need_notification=True):
        return 2

    # Le nombre de notifications créées sert de mesure commune aux deux brokers
    k.step("1. État initial")
    before = k.count_notifications()
    print(f"    notifications existantes : {before}")

    stopped = False
    ready = False
    try:
        k.step(f"2. Coupure du broker {args.broker}")
        res = k.broker_compose("stop")
        if res.returncode != 0:
            print("Échec de l'arrêt du broker :\n" + res.stderr)
            return 2
        stopped = True

        k.step(f"3. Envoi de {args.count} commandes PENDANT la panne")
        results = k.send_commandes(args.count, args.interval)
        report.check(all(status == 201 for status, _ in results),
                     "toutes les commandes répondent 201 (la panne ne bloque pas les commandes)")
        slowest = max(duration for _, duration in results)
        print(f"    requête la plus lente : {slowest:.2f}s")
    finally:
        # Quoi qu'il arrive (erreur, Ctrl+C), on ne laisse pas le broker arrêté
        if stopped:
            k.step("4. Redémarrage du broker")
            start = time.monotonic()
            k.broker_compose("start")
            ready = k.wait_until(lambda: k.broker_health() == "healthy", timeout=120, interval=3.0)
            print(f"    prêt en {time.monotonic() - start:.0f}s environ")
    report.check(ready, "le broker est de nouveau « healthy »")
    if not ready:
        return report.finish()

    k.step("5. Bilan des événements après la panne")
    time.sleep(15)  # laisse les clients se reconnecter et consommer
    published = (k.count_notifications() or 0) - (before or 0)
    lost = args.count - published
    print(f"    événements de la panne arrivés au consommateur : {published} / {args.count}")
    if lost > 0:
        print(f"    CONSTAT : {lost} événement(s) PERDU(S) (pas d'outbox ni de réessai côté producteur)")

    k.step("6. Commande de contrôle : le système a-t-il repris ?")
    recovered = False
    for attempt in range(1, 6):
        count = k.count_notifications() or 0
        status, duration = k.post_commande()
        time.sleep(3)
        print(f"    essai {attempt} : HTTP {status} en {duration:.2f}s")
        if (k.count_notifications() or 0) > count:
            recovered = True
            break
    report.check(recovered, "un nouvel événement est bien reçu après le retour du broker")
    report.check(k.wait_until(lambda: k.consumer_lag() == 0, timeout=60, interval=1.0),
                 "plus aucun message en attente")

    return report.finish()


if __name__ == "__main__":
    sys.exit(main())
