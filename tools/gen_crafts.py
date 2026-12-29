#!/usr/bin/env python3
"""クラフト表（1段）を作る。Bazaar で扱う品目だけを残す。

使い方:
  python3 tools/gen_crafts.py <NotEnoughUpdates-REPO の items フォルダ> <出力 JSON>

レシピは NotEnoughUpdates-REPO（MIT ライセンス、Copyright (c) 2020 Moulberry）の
items/<ID>.json の recipes（type が crafting のもの）から取る。
Bazaar の品目は Hypixel の公開 API（api.hypixel.net、キー不要）から取る。
"""
import glob
import json
import os
import re
import sys
import urllib.request

ID = re.compile(r"^[A-Z0-9_]+$")
SLOTS = [col + row for col in "ABC" for row in "123"]


def bazaar_ids():
    with urllib.request.urlopen("https://api.hypixel.net/v2/skyblock/bazaar", timeout=60) as r:
        return set(json.load(r)["products"].keys())


def parse_slot(value):
    """スロットの文字（例 "GOLD_INGOT:32"）を (ID, 個数) にする。空なら None、読めなければ "bad"。"""
    if not value:
        return None
    parts = value.split(":")
    if not ID.match(parts[0]):
        return "bad"
    if len(parts) == 1:
        return parts[0], 1
    if len(parts) == 2 and parts[1].isdigit():
        return parts[0], int(parts[1])
    return "bad"


def main():
    items_dir, out_path = sys.argv[1], sys.argv[2]
    bazaar = bazaar_ids()
    seen = set()
    rows = []
    for path in sorted(glob.glob(os.path.join(items_dir, "*.json"))):
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
        output = data.get("internalname") or os.path.splitext(os.path.basename(path))[0]
        for rec in data.get("recipes") or []:
            if rec.get("type") != "crafting":
                continue
            ingredients = {}
            bad = False
            for slot in SLOTS:
                p = parse_slot(rec.get(slot, ""))
                if p == "bad":
                    bad = True
                    break
                if p is None:
                    continue
                ingredients[p[0]] = ingredients.get(p[0], 0) + p[1]
            if bad or not ingredients:
                continue
            if output not in bazaar or output in ingredients:
                continue
            if any(i not in bazaar for i in ingredients):
                continue
            count = int(rec.get("count", 1) or 1)
            key = (output, count, tuple(sorted(ingredients.items())))
            if key in seen:
                continue
            seen.add(key)
            rows.append({"output": output, "count": count, "ingredients": dict(sorted(ingredients.items()))})
    rows.sort(key=lambda r: (r["output"], json.dumps(r["ingredients"], sort_keys=True)))
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(rows, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print(f"{len(rows)} recipes written to {out_path}")


if __name__ == "__main__":
    main()
