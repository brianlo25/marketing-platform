#!/usr/bin/env python3
"""Batch reach load test (PRD PLT-010, 7.1: 100,000 in-app messages within 5 minutes locally).

Imports a STATIC audience of N user ids (CSV), creates an in-app template and a send-now scheduled task, then polls
the task report until every message is delivered. Prints the time to dispatch and deliver, the throughput and the
final report. In-app messages need no contact data, so the user ids do not have to exist in mock-service.

  python scripts/loadtest/batch_reach.py --users 100000
  python scripts/loadtest/batch_reach.py --users 10000 --deadline 120

Needs the local stack (docker compose + services with the local profile); every call goes through the gateway.
"""
import argparse
import json
import os
import random
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "lib"))
import mkt  # noqa: E402


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--users", type=int, default=100_000)
    parser.add_argument("--deadline", type=int, default=300, help="seconds allowed for delivery (PRD 7.1: 300)")
    parser.add_argument("--gateway", default=os.environ.get("MKT_GATEWAY", "http://localhost:8080"))
    parser.add_argument("--audience-id", help="reuse an imported STATIC audience of --users members")
    args = parser.parse_args()
    if not 1 <= args.users <= 100_000:
        parser.error("--users must be 1-100000 (the CSV import limit)")

    gateway = mkt.Client(args.gateway, timeout=900)
    operator = gateway.admin_token("loadtest-operator", "OPERATOR")
    if args.audience_id:
        audience_id = args.audience_id
        print(f"audience {audience_id}: reused")
    else:
        base_user = random.randint(10**12, 9 * 10**12)
        lines = ["userId"] + [str(base_user + i) for i in range(args.users)]
        csv = (chr(10).join(lines) + chr(10)).encode("utf-8")
        body, content_type = mkt.multipart({"name": f"loadtest batch {int(time.time())}"},
                                           {"file": ("users.csv", csv, "text/csv")})
        imported = time.perf_counter()
        audience = gateway.ok("POST", "/api/v1/admin/audiences/import", token=operator, raw=body,
                              content_type=content_type)
        audience_id = audience["audience"]["id"]
        print(f"audience {audience_id}: {args.users} users imported in {time.perf_counter() - imported:.0f}s "
              f"(reuse it with --audience-id {audience_id})")

    template = gateway.ok("POST", "/api/v1/admin/templates", {
        "name": f"loadtest-{int(time.time())}", "channel": "IN_APP", "title": "{{campaignName}} 開跑",
        "content": "限時活動開跑，快來看看", "link": "app://campaign/1"}, token=operator)
    task = gateway.ok("POST", "/api/v1/admin/reach-tasks", {
        "name": f"loadtest batch {int(time.time())}", "taskType": "SCHEDULED", "channel": "IN_APP",
        "templateId": template["id"], "params": {"campaignName": "雙 11"}, "audienceId": audience_id,
        "sendNow": True}, token=operator)
    task_id = task["id"]

    started = time.perf_counter()
    gateway.ok("POST", f"/api/v1/admin/reach-tasks/{task_id}/schedule", token=operator)
    print(f"task {task_id} scheduled; waiting for {args.users} deliveries (deadline {args.deadline}s)")

    # progress from the execution (not cached; the report is cached for 30 seconds, design 01 section 3.6)
    last_print = 0.0
    execution = {}
    while True:
        execution = gateway.ok("GET", f"/api/v1/admin/reach-tasks/{task_id}/executions", token=operator) or {}
        elapsed = time.perf_counter() - started
        if elapsed - last_print >= 5:
            print(f"  {elapsed:6.1f}s shards {execution.get('shardDone', 0)}/{execution.get('shardTotal', '?')} "
                  f"({execution.get('status', 'PENDING')})")
            last_print = elapsed
        if execution.get("status") == "COMPLETED" or (execution.get("dispatchFinished")
                                                      and execution.get("shardDone") == execution.get("shardTotal")):
            break
        if elapsed > args.deadline * 3:
            print("FAIL: delivery did not finish", file=sys.stderr)
            sys.exit(1)
        time.sleep(1)
    dispatched_at = time.perf_counter() - started
    report = mkt.wait_until("the report", lambda: (lambda r: r if int(r["delivered"]) >= args.users else None)(
        gateway.ok("GET", f"/api/v1/admin/reach-tasks/{task_id}/report", token=operator)), timeout_s=60,
        interval_s=2)

    total = dispatched_at
    if execution.get("startedAt") and execution.get("finishedAt"):
        server = (mkt.datetime.fromisoformat(execution["finishedAt"])
                  - mkt.datetime.fromisoformat(execution["startedAt"])).total_seconds()
    else:
        server = None
    summary = {
        "taskId": task_id,
        "users": args.users,
        "deliveredSeconds": round(total, 1),
        "serverSeconds": round(server, 1) if server is not None else None,
        "messagesPerSecond": round(args.users / total, 1),
        "withinDeadline": total <= args.deadline,
        "report": report,
    }
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    if total > args.deadline:
        print(f"FAIL: took {total:.0f}s, deadline {args.deadline}s", file=sys.stderr)
        sys.exit(1)
    print(f"OK: {args.users} in-app messages delivered in {total:.0f}s")


if __name__ == "__main__":
    main()
