"""Smoke checks against a running local test instance. Creates real test accounts and orders."""

import http.cookiejar
import json
import secrets
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8080"
PROFILE = dict(city="Bengaluru", diet="veg", allergens=["peanut"], budget=500)


def request(path, data=None, headers=None, expected=200, opener=None, method=None):
    req = urllib.request.Request(
        BASE + path,
        json.dumps(data).encode() if data is not None else None,
        {"Content-Type": "application/json", **(headers or {})},
        method=method,
    )
    try:
        response = (opener or urllib.request.build_opener()).open(req, timeout=20)
    except urllib.error.HTTPError as e:
        response = e
    body = response.read()
    assert response.code == expected, (path, response.code, body[:500])
    return json.loads(body) if body and expected == 200 else None


def token(**overrides):
    return request("/api/eval/token", {**PROFILE, **overrides})["token"]


def rpc(bearer, method, params):
    data = request(
        "/mcp",
        dict(jsonrpc="2.0", id=1, method=method, params=params),
        {
            "Authorization": "Bearer " + bearer,
            "Accept": "application/json, text/event-stream",
        },
    )
    assert "result" in data, data
    return data["result"]


def call(user, name, **args):
    return rpc(user, "tools/call", {"name": name, "arguments": args})


def ok(user, name, **args):
    result = call(user, name, **args)
    assert not result.get("isError"), result
    return result["structuredContent"]


def reject(user, name, **args):
    assert call(user, name, **args)["isError"], name


def auth():
    opener = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
    )

    def send(path, body=None, code=200):
        csrf = request("/api/csrf", opener=opener)["token"]
        return request("/api/" + path, body, {"X-CSRF-TOKEN": csrf}, code, opener)

    credentials = dict(
        email=secrets.token_hex(10) + "@example.org", password=secrets.token_hex(12)
    )
    data = dict(
        **credentials,
        profile=dict(**PROFILE, address="Test location", lat=12.96, lng=77.6),
    )
    request("/api/signup", data, expected=403)
    send("signup", data)
    assert send("profile")["diet"] == "veg"
    send("logout", {})
    send("profile", code=401)
    send("login", dict(credentials, password="incorrect"), 401)
    send("login", credentials)
    assert send("profile")["allergens"] == ["peanut"]
    request("/api/eval/token", dict(PROFILE, diet="invalid"), expected=400)
    request("/api/eval/token", dict(PROFILE, allergens=["unknown"]), expected=400)
    request("/mcp", {}, expected=401)
    print(
        "Session, CSRF, logout, profile, evaluation validation and anonymous access passed"
    )


def commerce():
    a, b = token(), token()
    assert a != b
    tools = rpc(a, "tools/list", {})["tools"]
    assert len(tools) >= 8 and all(
        t["inputSchema"] and t["outputSchema"] for t in tools
    )
    menu = ok(a, "get_menu", restaurant_id="R001")["dishes"]
    assert menu and all(
        d["veg_type"] == "veg" and "peanut" not in d["allergens"] for d in menu
    )
    assert all(
        d["price"] <= 300 and d["eta_minutes"] <= 30 and d["spice_level"] >= 4
        for d in ok(
            a, "search_restaurants", max_price=300, max_eta_minutes=30, min_spice=4
        )["dishes"]
    )
    reject(a, "add_to_cart", dish_id="D0002")
    reject(a, "add_to_cart", dish_id="D0301")
    reject(token(diet="jain"), "add_to_cart", dish_id="D0001")
    reject(a, "add_to_cart", dish_id="D0001", quantity=0)
    reject(a, "add_to_cart", dish_id="D0001", quantity=2)
    reject(token(allergens=["gluten"]), "add_to_cart", dish_id="D0003")
    assert not ok(a, "view_cart")["items"]
    ok(a, "add_to_cart", dish_id="D1511")
    assert not ok(b, "view_cart")["items"]
    reject(a, "place_order")
    old = ok(a, "preview_order")["confirmation_id"]
    ok(a, "update_cart_item", dish_id="D1511", quantity=2)
    reject(a, "place_order", confirmation_id=old)
    preview = ok(a, "preview_order")
    assert preview["total"] == 228
    key = preview["confirmation_id"]
    reject(b, "place_order", confirmation_id=key)
    with ThreadPoolExecutor(2) as pool:
        results = list(
            pool.map(lambda _: call(a, "place_order", confirmation_id=key), range(2))
        )
    placed = [r["structuredContent"] for r in results if not r["isError"]]
    assert len(placed) == 1
    order = placed[0]["order_id"]
    reject(b, "track_order", order_id=order)
    reject(b, "cancel_order", order_id=order)
    assert ok(a, "cancel_order", order_id=order)["status"] == "CANCELLED"
    assert ok(a, "track_order", order_id=order)["status"] == "CANCELLED"
    c = token(budget=3000)
    ok(c, "add_to_cart", dish_id="D0001", quantity=6)
    key = ok(c, "preview_order")["confirmation_id"]
    reject(c, "place_order", confirmation_id=key, confirm_extra=True)
    assert ok(c, "place_order", confirmation_id=key)["extra_confirmation_required"]
    reject(c, "place_order", confirmation_id=key)
    assert (
        ok(c, "place_order", confirmation_id=key, confirm_extra=True)["status"]
        == "PLACED"
    )
    print(
        "MCP catalogue, guardrails, isolation, concurrent checkout, cancellation and second approval passed"
    )


def say(user, s):
    r = urllib.request.Request(
        BASE + "/api/chat",
        json.dumps(dict(message=s)).encode(),
        {"Content-Type": "application/json", "Authorization": "Bearer " + user},
    )
    rows = urllib.request.urlopen(r, timeout=30).read().decode().strip().split("\n\n")
    last = json.loads(rows[-1].split("data:")[1])
    return last


def conversation():
    u = token()
    assert say(u, "make it two")["kind"] == "question"
    assert say(u, "pav bhaji under 300")["kind"] == "preview"
    assert say(u, "make it two")["data"]["total"] == 228
    assert say(u, "yes")["kind"] == "order"
    assert say(u, "yes")["kind"] == "question"
    assert say(u, "track order")["kind"] == "order"
    assert say(u, "cancel order")["data"]["status"] == "CANCELLED"
    assert say(u, "300 ke andar kuch spicy peanuts nahi")["kind"] == "preview"
    assert say(u, "no")["kind"] == "idle"
    assert say(u, "yes")["kind"] == "question"
    print("Conversation, replay, cancellation and Hinglish passed")


if __name__ == "__main__":
    auth()
    commerce()
    conversation()
