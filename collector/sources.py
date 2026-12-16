"""Источники турпакетов: Eshet и общий движок (Ophir, Kishrei Teufa, Mona)."""
import datetime
import html
import json
import re
import time
from urllib.parse import urljoin, quote

import requests

UA = ("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
PAUSE = 0.6

session = requests.Session()
session.headers.update({"User-Agent": UA, "Accept-Language": "he-IL,he;q=0.9,en;q=0.8"})


def get(url):
    time.sleep(PAUSE)
    r = session.get(url, timeout=40)
    r.raise_for_status()
    r.encoding = r.encoding or "utf-8"
    return r.text


def text(s):
    s = re.sub(r"<[^>]+>", " ", s or "")
    return " ".join(html.unescape(s).split())


def iso_from_dmy(s):
    """'20.12.2026' / '01/02/27' -> '2026-12-20'."""
    m = re.match(r"\s*(\d{1,2})[./](\d{1,2})[./](\d{2,4})", s or "")
    if not m:
        return None
    d, mo, y = m.groups()
    y = int(y)
    if y < 100:
        y += 2000
    return f"{y:04d}-{int(mo):02d}-{int(d):02d}"


# ---------------------------------------------------------------- Eshet

def _next_data(page):
    m = re.search(r'id="__NEXT_DATA__"[^>]*>(.*?)</script>', page, re.S)
    return json.loads(m.group(1)) if m else None


def _eshet_item(p):
    pr = p.get("Price") or {}
    cap = p.get("Capacity") or {}
    an = p.get("AnalyticsData") or {}
    adults = cap.get("Adults") or an.get("totalPassengers") or 2
    children = (cap.get("Children") or 0)
    infants = cap.get("Infants") or 0
    total = pr.get("PriceAfterDiscount")
    if not total:
        return None
    pax = adults + children + infants
    before = pr.get("PriceBeforeDiscount") or total
    link = p.get("PromoLink") or ""
    return {
        "id": f"eshet-{p.get('Id')}",
        "agency": "eshet",
        "destination": (p.get("DestinationName") or an.get("destination") or "").strip(),
        "dest_code": str(p.get("DestinationCode") or ""),
        "hotel": (p.get("HotelName") or p.get("SubTitle") or "").strip(),
        "stars": p.get("Stars") or an.get("hotelStars") or 0,
        "board": (p.get("BoardHebrew") or an.get("basis") or "").strip(),
        "start": iso_from_dmy(p.get("StartDate")),
        "end": iso_from_dmy(p.get("EndDate")),
        "nights": (p.get("Conditions") or {}).get("TotalNights") or an.get("totalDays"),
        "adults": adults,
        "children": children + infants,
        "currency": pr.get("CurrencySymbole") or "$",
        "price_total": round(float(total)),
        "price_pp": round(float(total) / max(pax, 1)),
        "price_before": round(float(before)),
        "flight": " ".join(x for x in [an.get("flightAirline"), an.get("flightDirect")] if x),
        "url": urljoin("https://www.eshet.com", quote(link, safe="/?=&%:._-")),
        "image": p.get("Img") or "",
        "kind": "package",
    }


def collect_eshet(log):
    base = "https://www.eshet.com"
    start = get(base + "/deals/")
    pages = {"/deals/"}
    pages |= set(re.findall(r'href="(?:https://www\.eshet\.com)?(/deals/[a-z0-9-]+(?:/[a-z0-9-]+)?/?)"', start))
    pages = {p if p.endswith("/") else p + "/" for p in pages}
    pages.discard("/deals/dealdetails/")
    items = {}
    for path in sorted(pages):
        try:
            page = start if path == "/deals/" else get(base + path)
            nd = _next_data(page)
        except Exception as e:  # noqa: BLE001
            log(f"eshet {path}: {e}")
            continue
        if not nd:
            continue
        groups = nd["props"]["initialState"]["general"].get("promotionGroups") or []
        for g in groups:
            for p in g.get("Promotions") or []:
                it = _eshet_item(p)
                if it:
                    items[it["id"]] = it
    log(f"eshet: страниц {len(pages)}, предложений {len(items)}")
    return list(items.values())


# --------------------------------------- Общий движок (Ophir / KT / Mona)

ENGINE_SITES = {
    "ophir": {"base": "https://www.ophirtours.co.il",
              "prefixes": ["/hotelpakage", "/holidays", "/lastminute", "/last-minute", "/deals"]},
    "kishrey": {"base": "https://www.kishrey-teufa.co.il",
                "prefixes": ["/deals"]},
    "mona": {"base": "https://www.monatours.co.il",
             "prefixes": ["/vacationPackages", "/last-minute", "/Deals", "/deals"]},
}
MAX_PAGES = 140

HEB_NUM = {"אחד": 1, "אחת": 1, "שני": 2, "שתי": 2, "שניים": 2, "שלושה": 3, "שלוש": 3,
           "שלושת": 3, "ארבעה": 4, "ארבע": 4, "חמישה": 5, "חמש": 5, "יחיד": 1}


def parse_composition(s):
    """'מחיר לאדם בהרכב שני מבוגרים ושני ילדים' -> (2, 2)."""
    adults, children = 2, 0
    if "זוג" in s and "מבוגר" not in s:
        return 2, (2 if "+2" in s or "שני ילדים" in s else 1 if "+1" in s or "ילד" in s else 0)
    m = re.search(r"(\S+)\s+מבוגרים", s)
    if m:
        w = m.group(1).lstrip("ו")
        adults = HEB_NUM.get(w, int(w) if w.isdigit() else 2)
    elif "מבוגר" in s or "יחיד" in s:
        adults = 1
    m = re.search(r"(\S+)\s+ילדים", s)
    if m:
        w = m.group(1).lstrip("ו")
        children = HEB_NUM.get(w, int(w) if w.isdigit() else 0)
    elif re.search(r"\bו?ילד\b", s):
        children = 1
    return adults, children


CARD_SPLIT = re.compile(r'component="[a-z]+/singleOpendPromotion"')
DATE_RE = re.compile(r"(\d{1,2})[./](\d{1,2})(?:[./](\d{2,4}))?")


def _date(d, mo, y, today):
    d, mo = int(d), int(mo)
    if y:
        y = int(y) + (2000 if int(y) < 100 else 0)
    else:
        y = today.year if mo >= today.month - 1 else today.year + 1
    try:
        return datetime.date(y, mo, d).isoformat()
    except ValueError:
        return None


def parse_engine_cards(page, agency, base, today=None):
    today = today or datetime.date.today()
    out = []
    parts = CARD_SPLIT.split(page)[1:]
    for c in parts:
        c = c.split('component="', 1)[0]
        href = re.search(r'(?:href|data-link)="\s*([^"]*searchPromotion\.do[^"]*)"', c)
        price = re.search(r'class="currency(?:-symbol)?">([^<]*)</span>\s*([\d,]+)', c)
        hotel = re.search(r'__(?:hotelName|text-hotel)[^"]*"[^>]*title="([^"]*)"', c)
        if not href or not price or not hotel or not hotel.group(1).strip():
            continue
        typ = re.search(r'comp-singleOpendPromotion\s+([A-Z_]{4,})', c)
        cat = re.search(r'"item_category":\s*"([^"]+)"', c)
        typ = typ.group(1) if typ else ""
        cat = cat.group(1) if cat else ""
        if typ == "HOTEL_FLIGHT_PACKAGE" or cat == "חבילת נופש":
            kind = "package"
        elif "מאורגנ" in cat or "ORG" in typ:
            kind = "organized"
        else:
            continue  # только отель, только перелёт, отели в Израиле — пропускаем
        t = text(c)
        dm = t.split("בין התאריכים,", 1)[-1]
        ds = DATE_RE.findall(dm)[:2]
        start = _date(*ds[0], today) if ds else None
        end = _date(*ds[1], today) if len(ds) > 1 else None
        if start and end and end < start:
            y = int(end[:4]) + 1
            end = f"{y}{end[4:]}"
        stars = re.search(r'data-rating="(\d)', c)
        nights = re.search(r"(\d+)\s*לילות", t)
        board = ""
        bm = re.search(r'class="hotelBoard">(.*?)</span>', c, re.S)
        if bm:
            board = text(bm.group(1))
        else:
            im = re.search(r'__text-info">(.*?)</div>', c, re.S)
            if im:
                for sp in re.findall(r"<span[^>]*>(.*?)</span>", im.group(1), re.S):
                    v = text(sp)
                    if v and "לילות" not in v and "העברות" not in v:
                        board = v
                        break
        tail = c.split("__price-composition", 1)[-1].split("</footer>", 1)[0]
        cm = re.search(r"מחיר לאדם(?: בהרכב)?\s*([^$€₪\d<]{0,40})", text(tail))
        comp = ("מחיר לאדם בהרכב " + cm.group(1).strip()) if cm else "מחיר לאדם"
        adults, children = parse_composition(comp)
        heading = re.search(r'__heading[^"]*"[^>]*>(.*?)</h3>', c, re.S)
        loc = re.search(r'value="([A-Z]{3})" class="returnLocation"', c) or \
            re.search(r'"item_name":\s*"([A-Z]{3})"', c)
        img = re.search(r'<img[^>]*?(?:data-src="([^"]+)"[^>]*src="[^"]*"|src="([^"]+)")', c)
        img = next((x for x in (img.groups() if img else ()) if x and "lazy" not in x), "")
        if not img:
            m2 = re.search(r'data-src="([^"]+)"', c)
            img = m2.group(1) if m2 else ""
        pp = int(price.group(2).replace(",", ""))
        hotel_name = html.unescape(hotel.group(1)).strip()
        cur = price.group(1).strip() or "$"
        out.append({
            "id": f"{agency}-{hotel_name}-{start}-{end}-{adults}-{children}",
            "agency": agency,
            "destination": text(heading.group(1)) if heading else "",
            "dest_code": loc.group(1) if loc else "",
            "hotel": hotel_name,
            "stars": int(stars.group(1)) if stars else 0,
            "board": board,
            "start": start,
            "end": end,
            "nights": int(nights.group(1)) if nights else None,
            "adults": adults,
            "children": children,
            "currency": cur,
            "price_total": pp * (adults + children),
            "price_pp": pp,
            "price_before": pp * (adults + children),
            "flight": "",
            "url": urljoin(base, html.unescape(href.group(1).strip())),
            "image": urljoin(base, html.unescape(img)) if img else "",
            "composition": comp,
            "kind": kind,
        })
    return out


def collect_engine(agency, log):
    cfg = ENGINE_SITES[agency]
    base = cfg["base"]
    host = re.escape(base.split("//")[1])
    queue, seen, items = ["/"], set(), {}
    while queue and len(seen) < MAX_PAGES:
        path = queue.pop(0)
        if path in seen:
            continue
        seen.add(path)
        try:
            page = get(base + path)
        except Exception as e:  # noqa: BLE001
            log(f"{agency} {path}: {e}")
            continue
        for it in parse_engine_cards(page, agency, base):
            items[it["id"]] = it
        for link in re.findall(r'href="(?:https://' + host + r')?(/[^"#?:]+\.html)"', page):
            if any(link.lower().startswith(p.lower()) for p in cfg["prefixes"]) and link not in seen:
                queue.append(link)
    log(f"{agency}: страниц {len(seen)}, предложений {len(items)}")
    return list(items.values())


SOURCES = {
    "eshet": collect_eshet,
    "ophir": lambda log: collect_engine("ophir", log),
    "kishrey": lambda log: collect_engine("kishrey", log),
    "mona": lambda log: collect_engine("mona", log),
}
