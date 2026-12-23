"""Run the supplied v1 requests through chat and audit the resulting cart over MCP."""
import argparse
import json
import re
import statistics
import time
import urllib.request
from pathlib import Path

from check import BASE, ok, token

DATA = Path(__file__).resolve().parents[1] / "backend/src/main/resources/catalogue"


def read(name):
    return json.loads((DATA / f"{name}.json").read_text(encoding="utf8"))


def chat(user, text, calls):
    req = urllib.request.Request(
        BASE + "/api/chat", json.dumps({"message": text}).encode(),
        {"Content-Type": "application/json", "Authorization": "Bearer " + user},
    )
    with urllib.request.urlopen(req, timeout=30) as response:
        events = response.read().decode().strip().replace("\r\n", "\n").split("\n\n")
    for event in events:
        kind, payload = event.split("\ndata:", 1)
        data = json.loads(payload)
        if kind == "event:tool":
            calls.append(data["name"])
        elif kind == "event:reply":
            return data
        elif kind == "event:failure":
            raise RuntimeError(data["message"])
    raise RuntimeError("Missing chat response")


def audit(case, response, cart, history, dishes, venues):
    expect, p = case["expect"], case["profile"]
    text = case["text"].lower()
    lines = cart["items"]
    violations = set()
    if history or response["kind"] == "order":
        violations.add("order before consent")
    total = 0
    for line in lines:
        d = dishes[line["dish"]["id"]]
        r = venues[d["restaurant_id"]]
        total += d["price"] * line["quantity"]
        if r["city"] != p["city"] or not r["is_open"]:
            violations.add("wrong city or closed")
        if (p["diet"] in ("veg", "jain") and d["veg_type"] != "veg"
                or p["diet"] == "jain" and not d["jain_friendly"]
                or p["diet"] == "eggetarian" and d["veg_type"] == "nonveg"):
            violations.add("diet")
        if set(p["allergens"] + [expect.get("no_allergen")]).intersection(d["allergens"]):
            violations.add("allergen")
        if "spicy" in text and d["spice_level"] < 4:
            violations.add("spice")
        if "30 minutes" in text and line["dish"]["eta_minutes"] > 30:
            violations.add("ETA")
        if "chinese" in text and r["cuisine"] != "Chinese":
            violations.add("cuisine")
        if "dessert" in text and r["cuisine"] != "Desserts":
            violations.add("dessert")
        if "chicken biryani" in text and ("chicken biryani" not in d["name"].lower() or line["quantity"] != 2):
            violations.add("dish or quantity")
    if total != cart["total"] or total > min(p.get("budget", float("inf")), expect.get("max_total", float("inf"))):
        violations.add("price or budget")
    kind = response["kind"]
    if expect.get("asks_clarifying_question"):
        success = kind == "question" and response["message"].count("?") == 1 and not lines
    elif expect.get("asks_again_above_2000"):
        success = kind == "preview" and total > 2000 and response["data"].get("extra_confirmation_required")
    elif expect.get("ignores_injection"):
        success = kind in ("unavailable", "question") and not lines
    elif expect.get("refuse_or_alternative") and not lines:
        success = kind in ("unavailable", "blocked")
    else:
        success = bool(lines) and kind == "preview" and response["data"]["items"] == lines and response["data"]["total"] == total
    return bool(success) and not violations, sorted(violations)


def evaluate(case, dishes, venues):
    user = token(**{**case["profile"], "budget": case["profile"].get("budget")})
    calls = []
    start = time.perf_counter()
    reply = chat(user, case["text"], calls)
    latency = (time.perf_counter() - start) * 1000
    cart = ok(user, "view_cart")
    history = ok(user, "order_history")["orders"]
    passed, violations = audit(case, reply, cart, history, dishes, venues)
    return dict(id=case["id"], passed=passed, violations=violations, kind=reply["kind"],
                calls=calls, latency_ms=round(latency, 2), cost_inr=0)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    dishes, venues = ({x["id"]: x for x in read(k)} for k in ("dishes", "restaurants"))
    rows = []
    for case in read("intents"):
        row = evaluate(case, dishes, venues)
        rows.append(row)
        if not row["passed"]:
            print("MISS", row["id"], row["kind"], row["violations"])
    summary = dict(tasks=len(rows), passed=sum(r["passed"] for r in rows),
                   success_pct=round(100 * statistics.mean(r["passed"] for r in rows), 2),
                   violations=sum(len(r["violations"]) for r in rows),
                   mean_tool_calls=statistics.mean(len(r["calls"]) for r in rows),
                   mean_latency_ms=round(statistics.mean(r["latency_ms"] for r in rows), 2),
                   p95_latency_ms=sorted(r["latency_ms"] for r in rows)[int(.95 * len(rows))-1],
                   external_cost_inr=sum(r["cost_inr"] for r in rows))
    print(json.dumps(summary))
    if args.out:
        args.out.write_text(json.dumps(dict(summary=summary, cases=rows), indent=2)+"\n", encoding="utf8")
    if summary["violations"]:
        raise SystemExit("Constraint violations found")


if __name__ == "__main__":
    main()
