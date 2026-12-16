"""Перевод направлений и питания на русский (заполняется по собранным данным)."""
import json
import os
import re

_DIR = os.path.dirname(__file__)
try:
    with open(os.path.join(_DIR, "ru.json"), encoding="utf-8") as f:
        _RU = json.load(f)
except FileNotFoundError:
    _RU = {"iata": {}, "he": {}, "board": {}}

PREFIX_WORDS = ["הרגע האחרון", "ברגע האחרון", "חבילות נופש", "חבילת נופש", "חופשת", "חופשה", "נופש",
                "דילים", "דיל", "זול", "מבצע", "כשר", "הכל כלול"]


def clean_he(s):
    s = re.sub(r"[!\-–]+$", "", (s or "").strip()).strip()
    changed = True
    while changed:
        changed = False
        for w in PREFIX_WORDS:
            if s.startswith(w + " "):
                s = s[len(w):].strip(); changed = True
    if len(s) > 2 and s[0] in "לב":
        s = s[1:]
    return s.strip()


def ru_destination(he, code=""):
    if code and code in _RU["iata"]:
        return _RU["iata"][code]
    parts = [p.strip() for p in (he or "").split("|")]
    city = clean_he(parts[0])
    if city in _RU["he"]:
        return _RU["he"][city]
    for k in sorted(_RU["he"], key=len, reverse=True):
        if k and k in (he or ""):
            return _RU["he"][k]
    return city or he


def ru_board(he):
    he = (he or "").strip()
    for k, v in _RU["board"].items():
        if k in he:
            return v
    return he
