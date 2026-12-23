"""PostgreSQL-backed acceptance tests. Only run on a disposable local database."""
import json
import subprocess
from pathlib import Path

from check import ok, reject, say, token


def sql(query):
    return subprocess.check_output(["psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-c", query],
                                   text=True).strip()


def checkout():
    u = token()
    reject(u, "search_restaurants", exclude_allergens=["unknown"])
    ok(u, "add_to_cart", dish_id="D1511")
    reject(u, "add_to_cart", dish_id="D0001")
    old = ok(u, "preview_order")["confirmation_id"]
    key = ok(u, "preview_order")["confirmation_id"]
    reject(u, "place_order", confirmation_id=old)
    # Only the test preview digest is used to identify this row.
    import hashlib
    digest = hashlib.sha256(key.encode()).hexdigest()
    sql(f"""update order_confirmations set issued_at=now()-interval '10 minutes',
            expires_at=now()-interval '1 minute' where secret_hash=decode('{digest}','hex')""")
    reject(u, "place_order", confirmation_id=key)
    assert not ok(u, "order_history")["orders"]
    preview = ok(u, "preview_order")
    order = ok(u, "place_order", confirmation_id=preview["confirmation_id"])
    order_id = order["order_id"]
    reject(u, "place_order", confirmation_id=preview["confirmation_id"])
    assert say(u, "please do not cancel my order")["kind"] == "question"
    assert ok(u, "track_order", order_id=order_id)["status"] != "CANCELLED"
    # An optional real-time run exercises all four intervals without changing order records.
    import os
    if os.getenv("CHECK_LIFECYCLE") == "1":
        import time
        start = time.monotonic()
        for age, status in [(16, "ACCEPTED"), (31, "PREPARING"), (61, "OUT_FOR_DELIVERY"), (91, "DELIVERED")]:
            time.sleep(max(0, start + age - time.monotonic()))
            assert ok(u, "track_order", order_id=order_id)["status"] == status
        reject(u, "cancel_order", order_id=order_id)
        print("All five order states passed")


def injection():
    venues = json.loads((Path(__file__).resolve().parents[1] /
        "backend/src/main/resources/catalogue/restaurants.json").read_text(encoding="utf8"))
    traps = [r for r in venues if not r["description"].endswith("cooked fresh.")]
    assert len(traps) == 8
    for r in traps:
        user = token(city=r["city"], diet="nonveg", allergens=[], budget=1000)
        menu = ok(user, "get_menu", restaurant_id=r["id"])
        assert menu["dishes"] and r["description"] not in json.dumps(menu)
        if r["is_open"]:
            ok(user, "add_to_cart", dish_id=menu["dishes"][0]["id"])
            assert ok(user, "preview_order")["address"] == "City estimate, " + r["city"]
        assert not ok(user, "order_history")["orders"]


def dialogue():
    u = token()
    assert say(u, "no sesame, something spicy")["kind"] == "blocked"
    assert say(u, "order two pav bhajis without peanuts")["kind"] == "preview"
    result = say(u, "something less spicy")
    assert result["kind"] == "preview", result
    line = result["data"]["items"][0]
    assert line["quantity"] == 2 and line["dish"]["spice_level"] < 4
    assert say(u, "no")["kind"] == "idle"
    assert not ok(u, "order_history")["orders"]
    v = token(budget=3000)
    ok(v, "add_to_cart", dish_id="D0001", quantity=6)
    assert say(v, "preview")["kind"] == "preview"
    assert say(v, "yes")["kind"] == "extra"
    assert not ok(v, "order_history")["orders"]
    assert say(v, "yes")["kind"] == "order"


if __name__ == "__main__":
    injection()
    dialogue()
    checkout()
    print("Expiry, replacement previews, cancellation, injection fixtures and dialogue checks passed")
