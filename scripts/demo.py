#!/usr/bin/env python3
"""End-to-end demo (PRD 4.4, PLT-012): campaign → audience → reach → users participate → outcomes.

Everything goes through the gateway (http://localhost:8080) with tokens from the mock token API, like a real
client. Steps:

  0. mock users: 30 new customers; 20 add to cart, 5 of those also pay an order
  1. audience A = "CART_ADD in the last 7 days AND no ORDER_PAID in the last 30 days" (and this run's city)
     → estimate → static snapshot
  2. coupon campaign "新客 100 元券" (stock 100, 1 per user, new customers in audience A) → submit → approve
  3. scheduled push task to audience A with the campaign as conversion goal → sent through the mock push channel
  4. users open and click the push, then participate and get the coupon; a user outside A is refused
  5. some winners pay an order with the coupon → redemption
  6. campaign outcome (participation, issued, redeemed) and task outcome (delivered, clicked, converted)
  7. coupon rush: 1,000 concurrent users for 100 coupons → exactly 100 wins (scripts/loadtest/participation_rush.py)

  python scripts/demo.py               # whole demo
  python scripts/demo.py --skip-rush   # without step 7

Needs the local stack: docker compose + all services with the local profile (README "啟動").
"""
import argparse
import os
import random
import subprocess
import sys
import time
from datetime import timedelta

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "lib"))
import mkt  # noqa: E402

gateway = mkt.Client()


def step(title):
    print(f"\n=== {title}")


def info(message):
    print(f"  {message}")


def generate_users(count, city):
    seed = random.randint(1, 10**9)
    result = gateway.ok("POST", "/mock/v1/users/generate", {"count": count, "seed": seed, "registeredDaysAgo": 3,
                                                            "city": city})
    return [int(u) for u in result["sampleUserIds"]]


def wait_for_audience_profiles(admin, users):
    def synced():
        for user in users:
            response = gateway.call("GET", f"/api/v1/admin/users/{user}/tags", token=admin)
            if response.code != 0:
                return False
        return True
    mkt.wait_until("user profiles in audience-service", synced, timeout_s=180, interval_s=2)


# temporary refusals: rate limited, eligibility service unavailable, system busy (docs/design/03-api.md 0.5)
RETRYABLE_CODES = {11003, 11014, 11015}


def participate(campaign_id, token, attempts=4):
    """Participates like a client should: on a temporary refusal it retries with the same Idempotency-Key."""
    key = mkt.idempotency_key()
    for attempt in range(1, attempts + 1):
        result = gateway.call("POST", f"/api/v1/app/campaigns/{campaign_id}/participations", token=token,
                              headers={"Idempotency-Key": key})
        if result.code not in RETRYABLE_CODES or attempt == attempts:
            return result
        time.sleep(attempt)


def behaviour_count(admin, user, event_type):
    tags = gateway.ok("GET", f"/api/v1/admin/users/{user}/tags", token=admin)
    return sum(int(b.get("count") or 0) for b in tags.get("behavior", []) if b.get("eventType") == event_type)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--skip-rush", action="store_true", help="skip the 1,000-user coupon rush (step 7)")
    args = parser.parse_args()

    operator = gateway.admin_token("demo-operator", "OPERATOR")
    approver = gateway.admin_token("demo-approver", "APPROVER")
    admin = gateway.admin_token("demo-admin", "ADMIN")

    # ------------------------------------------------------------------ 0
    step("0. mock users and behaviour")
    # a city of its own keeps this run apart from earlier demo runs
    city = f"Demo-{int(time.time())}"
    users = generate_users(30, city)
    carts, payers = users[:20], users[15:20]
    wait_for_audience_profiles(admin, users)
    for user in carts:
        gateway.ok("POST", "/mock/v1/events", {"userId": str(user), "type": "CART_ADD",
                                               "attributes": {"skuId": "SKU-1001", "quantity": 1}})
    for user in payers:
        gateway.ok("POST", "/mock/v1/orders", {"userId": str(user), "amount": "350.00"})
    mkt.wait_until("behaviour aggregates", lambda: all(behaviour_count(admin, u, "CART_ADD") >= 1 for u in carts)
                   and all(behaviour_count(admin, u, "ORDER_PAID") >= 1 for u in payers), timeout_s=120, interval_s=2)
    expected_members = sorted(set(carts) - set(payers))
    info(f"{len(users)} new customers; {len(carts)} added to cart; {len(payers)} of them paid → "
         f"{len(expected_members)} expected in audience A")

    # ------------------------------------------------------------------ 1
    step("1. audience A: cart in the last 7 days and no order in the last 30 days")
    rule = {"type": "AND", "children": [
        {"type": "BEHAVIOR", "eventType": "CART_ADD", "windowDays": 7, "aggregation": "COUNT", "operator": "GTE",
         "value": 1},
        {"type": "BEHAVIOR", "eventType": "ORDER_PAID", "windowDays": 30, "aggregation": "COUNT", "operator": "EQ",
         "value": 0},
        {"type": "ATTRIBUTE", "tag": "city", "operator": "EQ", "value": city}]}
    audience = gateway.ok("POST", "/api/v1/admin/audiences", {
        "name": f"demo A {int(time.time())}", "description": "scripts/demo.py", "type": "STATIC",
        "ruleTree": rule}, token=operator)
    audience_id = audience["audience"]["id"] if "audience" in audience else audience["id"]
    # the ES read model follows MySQL asynchronously (ADR-0008); snapshot once it has caught up
    seen = []

    def settled_estimate():
        e = gateway.ok("POST", "/api/v1/admin/audiences/estimate", {"ruleTree": rule}, token=operator)
        seen.append(int(e["estimatedCount"]))
        # two equal readings in a row at the expected count: cart adds and orders have both reached ES
        return e if seen[-2:] == [len(expected_members)] * 2 else None
    estimate = mkt.wait_until("the ES read model", settled_estimate, timeout_s=180, interval_s=5)
    info(f"audience {audience_id}; estimate {estimate['estimatedCount']} (source {estimate['source']}, "
         f"exact {estimate['exact']})")
    snapshot = gateway.ok("POST", f"/api/v1/admin/audiences/{audience_id}/snapshots", token=operator)
    snapshot_id = snapshot.get("snapshotId") or snapshot.get("id")
    snapshot = mkt.wait_until("snapshot", lambda: (lambda s: s if s["status"] in ("COMPLETED", "FAILED") else None)(
        gateway.ok("GET", f"/api/v1/admin/snapshots/{snapshot_id}", token=operator)), timeout_s=180, interval_s=2)
    members = []
    cursor = None
    while True:
        page = gateway.ok("GET", f"/api/v1/admin/snapshots/{snapshot_id}/members?size=1000"
                          + (f"&cursor={cursor}" if cursor else ""), token=operator)
        members += [int(m) for m in page["items"]]
        cursor = page.get("nextCursor")
        if not cursor:
            break
    demo_members = sorted(set(members) & set(users))
    info(f"snapshot {snapshot_id}: {snapshot['status']}, {snapshot['totalCount']} members "
         f"({len(demo_members)} from this demo, expected {len(expected_members)})")

    # ------------------------------------------------------------------ 2
    step("2. campaign 新客 100 元券 → submit → approve (preheat)")
    start = mkt.now() - timedelta(minutes=1)
    campaign = gateway.ok("POST", "/api/v1/admin/campaigns", {
        "name": f"新客 100 元券 {time.strftime('%H%M%S')}", "description": "scripts/demo.py",
        "playType": "COUPON_CLAIM", "startAt": mkt.iso(start), "endAt": mkt.iso(start + timedelta(days=3)),
        "budgetAmount": 10000.00,
        "eligibility": {"newCustomerOnly": True, "audienceId": audience_id},
        "limits": {"total": 1},
        "prizes": [{"name": "100 元券", "stockTotal": 100, "coupon": {
            "type": "FIXED_AMOUNT", "faceValue": 100.00, "minSpend": 500.00,
            "validity": {"type": "RELATIVE", "days": 7}}}]}, token=operator)
    campaign_id = campaign["id"]
    gateway.ok("POST", f"/api/v1/admin/campaigns/{campaign_id}/submit", token=operator)
    approved = gateway.ok("POST", f"/api/v1/admin/campaigns/{campaign_id}/approve", token=approver)
    info(f"campaign {campaign_id}: {approved['status']}, preheat {approved.get('preheatStatus')}")

    # ------------------------------------------------------------------ 3
    step("3. push task to audience A, goal: participation in the campaign")
    quiet = gateway.ok("GET", "/api/v1/admin/reach-settings/quiet-hours", token=admin)
    try:
        # the demo may run at night: turn quiet hours off for the demo and put them back afterwards
        gateway.ok("PUT", "/api/v1/admin/reach-settings/quiet-hours", {
            "start": "00:00", "end": "00:00", "channels": [], "deferJitterMinutes": 0}, token=admin)
        template = gateway.ok("POST", "/api/v1/admin/templates", {
            "name": f"demo-push-{int(time.time())}", "channel": "APP_PUSH", "title": "{{campaignName}}",
            "content": "{{nickname}}，新客限定 100 元券，立即領取！", "link": "app://campaign/{{campaignId}}"},
            token=operator)
        task = gateway.ok("POST", "/api/v1/admin/reach-tasks", {
            "name": f"demo push {int(time.time())}", "taskType": "SCHEDULED", "channel": "APP_PUSH",
            "templateId": template["id"], "params": {"campaignName": "新客 100 元券", "campaignId": campaign_id},
            "audienceId": audience_id, "sendNow": True,
            "conversionGoal": {"type": "CAMPAIGN_PARTICIPATION", "campaignId": campaign_id}}, token=operator)
        task_id = task["id"]
        gateway.ok("POST", f"/api/v1/admin/reach-tasks/{task_id}/schedule", token=operator)
        mkt.wait_until("task completed", lambda: gateway.ok(
            "GET", f"/api/v1/admin/reach-tasks/{task_id}", token=operator)["status"] == "COMPLETED",
            timeout_s=180, interval_s=2)
    finally:
        gateway.ok("PUT", "/api/v1/admin/reach-settings/quiet-hours", {
            "start": quiet["start"], "end": quiet["end"], "channels": quiet.get("channels") or [],
            "deferJitterMinutes": quiet.get("deferJitterMinutes") or 0}, token=admin)

    def task_messages():
        items, cursor = [], None
        while True:
            page = gateway.ok("GET", f"/api/v1/admin/reach-tasks/{task_id}/messages?size=500"
                              + (f"&cursor={cursor}" if cursor else ""), token=operator)
            items += page["items"]
            cursor = page.get("nextCursor")
            if not cursor:
                return items

    # receipts from the mock channel arrive within 0–5 seconds
    time.sleep(6)
    messages = task_messages()
    by_status = {}
    for m in messages:
        by_status[m["status"]] = by_status.get(m["status"], 0) + 1
    info(f"task {task_id}: {len(messages)} messages {by_status}")

    # ------------------------------------------------------------------ 4
    step("4. users open, click and participate")
    reached = [m for m in messages if m["status"] in ("SENT", "DELIVERED", "OPENED", "CLICKED")]
    winners = []
    for m in reached:
        user = int(m["userId"])
        token = gateway.app_token(user, device_id=f"demo-device-{user}")
        gateway.ok("POST", f"/api/v1/app/reach/messages/{m['messageId']}/open", token=token)
        gateway.ok("POST", f"/api/v1/app/reach/messages/{m['messageId']}/click", token=token)
        result = participate(campaign_id, token)
        if result.code == 0 and result.data["result"] == "WIN":
            winners.append((user, token))
        else:
            outcome = result.data["result"] if result.code == 0 else f"code {result.code} {result.body.get('message')}"
            info(f"user {user}: {outcome}")
    info(f"{len(reached)} reached users clicked; {len(winners)} won a coupon")
    outsider = users[25]
    refused = participate(campaign_id, gateway.app_token(outsider))
    info(f"user {outsider} (not in audience A) → code {refused.code}: {refused.body.get('message')}")

    # ------------------------------------------------------------------ 5
    step("5. winners pay with the coupon → redemption")
    buyers = winners[: max(1, len(winners) // 2)] if winners else []
    for user, token in buyers:
        # the coupon reaches the wallet asynchronously after the win (MKT_REWARD_GRANT)
        coupon = mkt.wait_until("coupon in the wallet", lambda: next(
            (c for c in gateway.ok("GET", "/api/v1/app/coupons", token=token)["items"]
             if str(c["campaignId"]) == str(campaign_id)), None), timeout_s=60)
        gateway.ok("POST", "/mock/v1/orders", {"userId": str(user), "amount": "880.00",
                                               "couponIds": [str(coupon["id"])]})
    info(f"{len(buyers)} orders paid with the coupon")

    # ------------------------------------------------------------------ 6
    step("6. outcomes")
    stats = mkt.wait_until("redemptions", lambda: (lambda s: s if int(s["redeemedCount"]) >= len(buyers) else None)(
        gateway.ok("GET", f"/api/v1/admin/campaigns/{campaign_id}/stats", token=operator)), timeout_s=120)
    info(f"campaign: participants {stats['participantCount']}, wins {stats['winCount']}, issued "
         f"{stats['issuedCount']}, redeemed {stats['redeemedCount']} (rate {stats['redemptionRate']}), "
         f"budget used {stats['budgetUsed']}")
    report = mkt.wait_until("task report", lambda: (lambda r: r if int(r["conversions"]) >= len(winners) else None)(
        gateway.ok("GET", f"/api/v1/admin/reach-tasks/{task_id}/report", token=operator)), timeout_s=90,
        interval_s=3)
    rates = report["rates"]
    info(f"task: target {report['targetCount']}, delivered {report['delivered']}, opened {report['opened']}, "
         f"clicked {report['clicked']}, conversions {report['conversions']} (delivery {rates['deliveryRate']}, "
         f"CTR {rates['ctr']}, conversion {rates['conversionRate']})")
    # the ES aggregation follows the MySQL report once the read model has caught up (ADR-0008)
    def summary_caught_up():
        rows = gateway.ok("GET", f"/api/v1/admin/reach-records/summary?taskId={task_id}", token=operator)
        return rows if rows and int(rows[0]["converted"]) >= int(report["conversions"]) else None
    rows = mkt.wait_until("ES summary", summary_caught_up, timeout_s=90, interval_s=3)
    if rows:
        for row in rows:
            info(f"summary {row['key']}: sent {row['sent']}, delivered {row['delivered']}, clicked {row['clicked']}, "
                 f"converted {row['converted']}")

    # ------------------------------------------------------------------ 7
    if not args.skip_rush:
        step("7. coupon rush: 1,000 concurrent users, 100 coupons")
        rush = os.path.join(os.path.dirname(__file__), "loadtest", "participation_rush.py")
        code = subprocess.call([sys.executable, rush, "--stock", "100", "--users", "1000", "--concurrency", "200"])
        if code != 0:
            sys.exit(code)
    print("\ndemo finished")


if __name__ == "__main__":
    main()
