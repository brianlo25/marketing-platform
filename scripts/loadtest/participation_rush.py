#!/usr/bin/env python3
"""Coupon rush load test (PRD PLT-010, 7.1): N users grab a coupon with stock S at the same moment.

Creates and publishes a COUPON_CLAIM campaign through the admin API, then fires one participation per user from a
thread pool and prints QPS, the latency distribution and the outcome. Checks the oversell rule: WIN count == stock.

  python scripts/loadtest/participation_rush.py --stock 100 --users 1000 --concurrency 200
  python scripts/loadtest/participation_rush.py --via-gateway   # through the gateway (IP limit 20/s applies)

By default participations go straight to campaign-service (http://localhost:8081) with the identity headers the
gateway would add, so the test measures the participation path rather than the per-IP gateway limit; admin calls
always go through the gateway. Needs the local stack (docker compose + services with the local profile).
"""
import argparse
import collections
import json
import os
import random
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "lib"))
import mkt  # noqa: E402


def publish_campaign(gateway, stock, operator, approver):
    start = mkt.now() - timedelta(minutes=1)
    body = {
        "name": f"loadtest rush {int(time.time())}",
        "description": "participation_rush.py",
        "playType": "COUPON_CLAIM",
        "startAt": mkt.iso(start),
        "endAt": mkt.iso(start + timedelta(hours=2)),
        "budgetAmount": None,
        "eligibility": {"newCustomerOnly": False},
        "limits": {"total": 1},
        "prizes": [{"name": "100 off", "stockTotal": stock, "coupon": {
            "type": "FIXED_AMOUNT", "faceValue": 100.00, "minSpend": 500.00,
            "validity": {"type": "RELATIVE", "days": 7}}}],
    }
    campaign = gateway.ok("POST", "/api/v1/admin/campaigns", body, token=operator)
    campaign_id = campaign["id"]
    gateway.ok("POST", f"/api/v1/admin/campaigns/{campaign_id}/submit", token=operator)
    approved = gateway.ok("POST", f"/api/v1/admin/campaigns/{campaign_id}/approve", token=approver)
    if approved.get("preheatStatus") != "DONE":
        raise RuntimeError(f"campaign {campaign_id} was not preheated: {approved}")
    return campaign_id


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--stock", type=int, default=100)
    parser.add_argument("--users", type=int, default=1000)
    parser.add_argument("--concurrency", type=int, default=200)
    parser.add_argument("--gateway", default=os.environ.get("MKT_GATEWAY", "http://localhost:8080"))
    parser.add_argument("--campaign-url", default=os.environ.get("MKT_CAMPAIGN_URL", "http://localhost:8081"))
    parser.add_argument("--via-gateway", action="store_true", help="send participations through the gateway")
    args = parser.parse_args()

    gateway = mkt.Client(args.gateway)
    operator = gateway.admin_token("loadtest-operator", "OPERATOR")
    approver = gateway.admin_token("loadtest-approver", "APPROVER")
    campaign_id = publish_campaign(gateway, args.stock, operator, approver)
    print(f"campaign {campaign_id}: stock {args.stock}, {args.users} users, concurrency {args.concurrency}")

    base_user = random.randint(10**12, 9 * 10**12)
    users = [base_user + i for i in range(args.users)]
    target = gateway if args.via_gateway else mkt.Client(args.campaign_url)
    tokens = {u: gateway.app_token(u) for u in users} if args.via_gateway else {}
    path = f"/api/v1/app/campaigns/{campaign_id}/participations"

    start_gate = threading.Event()

    def participate(user):
        start_gate.wait()
        headers = {"Idempotency-Key": mkt.idempotency_key()}
        if args.via_gateway:
            response = target.call("POST", path, token=tokens[user], headers=headers)
        else:
            headers.update(mkt.user_headers(user, client_ip=f"10.{user % 250}.{(user // 250) % 250}.1"))
            response = target.call("POST", path, headers=headers)
        outcome = (response.data or {}).get("result") if response.code == 0 else f"code {response.code}"
        return outcome, response.elapsed_ms, response.status

    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        futures = [pool.submit(participate, u) for u in users]
        started = time.perf_counter()
        start_gate.set()
        results = [f.result() for f in futures]
        elapsed = time.perf_counter() - started

    outcomes = collections.Counter(r[0] for r in results)
    latency = mkt.latency_summary([r[1] for r in results])
    wins = outcomes.get("WIN", 0)
    stats = mkt.wait_until("issued coupons", lambda: (lambda s: s if int(s["issuedCount"]) >= wins else None)(
        gateway.ok("GET", f"/api/v1/admin/campaigns/{campaign_id}/stats", token=operator)), timeout_s=120)
    report = {
        "campaignId": campaign_id,
        "requests": len(results),
        "elapsedSeconds": round(elapsed, 2),
        "qps": round(len(results) / elapsed, 1),
        "latency": latency,
        "outcomes": dict(outcomes),
        # answered with a business outcome (WIN, MISS, sold out, limits); 5xx and timeouts are failures
        "successRate": round(sum(1 for r in results if r[2] < 500) / len(results), 4),
        "winCount": wins,
        "issuedCount": int(stats["issuedCount"]),
        "oversold": wins > args.stock or int(stats["issuedCount"]) > args.stock,
    }
    print(json.dumps(report, indent=2, ensure_ascii=False))
    expected = min(args.stock, args.users)
    if wins != expected or report["oversold"]:
        print(f"FAIL: expected exactly {expected} wins", file=sys.stderr)
        sys.exit(1)
    print(f"OK: {wins} wins for stock {args.stock}, no oversell")


if __name__ == "__main__":
    main()
