#!/usr/bin/env python3
"""Charge POST /commandes (parcours complet) et mesure ce que le choix du broker change pour l'utilisateur.

Usage :  python test-brokerMsg/charge_application.py --broker kafka --count 5000 --parallel 20
Redémarrer notification-service avant chaque mesure (stockage en mémoire).
"""
import argparse
import sys
import time
from concurrent.futures import ThreadPoolExecutor

import broker_test_utils as k


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--broker", choices=["kafka", "rabbitmq"], default="kafka")
    parser.add_argument("--count", type=int, default=5000)
    parser.add_argument("--parallel", type=int, default=20)
    args = parser.parse_args()
    k.use_broker(args.broker)
    if not k.preflight():
        return 2

    before = k.count_notifications() or 0
    start = time.monotonic()
    with ThreadPoolExecutor(args.parallel) as pool:
        results = list(pool.map(lambda _: k.post_commande(), range(args.count)))
    elapsed = time.monotonic() - start
    k.wait_until(lambda: (k.count_notifications() or 0) - before >= args.count, timeout=30, interval=0.5)

    durations = sorted(d for _, d in results)

    def pct(p):
        return durations[min(len(durations) - 1, int(len(durations) * p))] * 1000

    print(f"broker={args.broker}  commandes={args.count}  parallélisme={args.parallel}")
    print(f"  débit           : {args.count / elapsed:.0f} commandes/s")
    print(f"  latence HTTP    : p50 {pct(.50):.1f} ms | p95 {pct(.95):.1f} ms | p99 {pct(.99):.1f} ms")
    print(f"  erreurs HTTP    : {sum(1 for s, _ in results if s != 201)}")
    print(f"  notifications   : {(k.count_notifications() or 0) - before} / {args.count}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
