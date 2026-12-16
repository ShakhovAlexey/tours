"""Сбор турпакетов: все агентства -> data/latest.json, changes.json, history.json.

Прошлые данные берутся из data/ (в GitHub Actions их скачивают из релиза data-latest).
"""
import datetime
import json
import os
import sys
import traceback

import requests

sys.path.insert(0, os.path.dirname(__file__))
from sources import SOURCES  # noqa: E402
from ru import ru_destination, ru_board  # noqa: E402

DATA = os.path.join(os.path.dirname(__file__), "..", "data")
BIG_DROP = 0.10
HISTORY_DAYS = 60
FALLBACK_RATES = {"$": 3.35, "€": 3.9, "£": 4.4, "₪": 1.0}


def log(msg):
    print(msg, flush=True)


def load(name, default):
    try:
        with open(os.path.join(DATA, name), encoding="utf-8") as f:
            return json.load(f)
    except Exception:  # noqa: BLE001
        return default


def save(name, obj):
    with open(os.path.join(DATA, name), "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, separators=(",", ":"))


def rates():
    r = dict(FALLBACK_RATES)
    try:
        js = requests.get("https://boi.org.il/PublicApi/GetExchangeRates", timeout=20).json()
        for x in js["exchangeRates"]:
            if x["key"] == "USD":
                r["$"] = x["currentExchangeRate"] / x["unit"]
            if x["key"] == "GBP":
                r["£"] = x["currentExchangeRate"] / x["unit"]
            if x["key"] == "EUR":
                r["€"] = x["currentExchangeRate"] / x["unit"]
    except Exception as e:  # noqa: BLE001
        log(f"курсы: {e}, беру запасные")
    return r


def main():
    os.makedirs(DATA, exist_ok=True)
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat()
    today = datetime.date.today().isoformat()
    prev = load("latest.json", {"items": [], "agencies": {}})
    history = load("history.json", {})
    prev_items = {i["id"]: i for i in prev.get("items", [])}
    rate = rates()

    items, agencies = [], {}
    for name, fn in SOURCES.items():
        try:
            got = fn(log)
            agencies[name] = {"ok": True, "count": len(got), "at": now}
            items += got
        except Exception as e:  # noqa: BLE001
            traceback.print_exc()
            old = [i for i in prev_items.values() if i["agency"] == name]
            agencies[name] = {"ok": False, "count": len(old), "error": str(e)[:200],
                              "at": prev.get("agencies", {}).get(name, {}).get("at")}
            items += old

    seen = set()
    clean = []
    for it in items:
        if it["id"] in seen or not it.get("start") or it["start"] < today:
            continue
        if it["currency"] == "₪":  # отели в Израиле, не турпакеты за границу
            continue
        seen.add(it["id"])
        r = rate.get(it["currency"], rate["$"])
        it["price_pp_ils"] = round(it["price_pp"] * r)
        it["price_total_ils"] = round(it["price_total"] * r)
        it["destination_ru"] = ru_destination(it["destination"], it.get("dest_code", ""))
        it["board_ru"] = ru_board(it.get("board", ""))
        it["first_seen"] = prev_items.get(it["id"], {}).get("first_seen", now)
        clean.append(it)
    clean.sort(key=lambda x: x["price_pp_ils"])

    changes = []
    for it in clean:
        old = prev_items.get(it["id"])
        if not old:
            if prev_items:
                changes.append({"type": "new", "id": it["id"], "price": it["price_pp"]})
            continue
        if it["price_pp"] < old["price_pp"]:
            drop = 1 - it["price_pp"] / old["price_pp"]
            changes.append({"type": "price_drop", "id": it["id"], "old": old["price_pp"],
                            "price": it["price_pp"], "big": drop >= BIG_DROP})
        elif it["price_pp"] > old["price_pp"]:
            changes.append({"type": "price_up", "id": it["id"], "old": old["price_pp"],
                            "price": it["price_pp"]})

    cutoff = (datetime.date.today() - datetime.timedelta(days=HISTORY_DAYS)).isoformat()
    for it in clean:
        h = history.setdefault(it["id"], [])
        if not h or h[-1][1] != it["price_pp"]:
            h.append([now[:16], it["price_pp"]])
    alive = {i["id"] for i in clean}
    history = {k: v for k, v in history.items() if k in alive or (v and v[-1][0] >= cutoff)}

    save("latest.json", {"generated_at": now, "rates": rate, "agencies": agencies, "items": clean})
    save("changes.json", {"generated_at": now, "changes": changes})
    save("history.json", history)
    log(f"итого: {len(clean)} предложений, изменений {len(changes)}; "
        + ", ".join(f"{k}={v['count']}{'' if v['ok'] else '(ошибка)'}" for k, v in agencies.items()))


if __name__ == "__main__":
    main()
