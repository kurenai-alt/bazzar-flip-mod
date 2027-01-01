#!/usr/bin/env python3
"""クラフト表（1段）を作る。材料はすべて Bazaar で扱う品目のものだけを残す。

使い方:
  python3 tools/gen_crafts.py <NotEnoughUpdates-REPO の items フォルダ> <出力 JSON>

完成品の売り先は2種類:
  "bazaar": 完成品も Bazaar で扱う品目（売り注文で売る）
  "ah":     完成品は Bazaar にない品目（AH の最安 BIN の1コイン下で、1個ずつ出す想定）
           AH は表示名で照合するので、表示名が他の品目と重ならないものだけを残す。
           「Enchanted Book」のように同じ名前の品目が多いものは除く。

レシピは NotEnoughUpdates-REPO（MIT ライセンス、Copyright (c) 2020 Moulberry）の
items/<ID>.json の recipes（type が crafting のもの）から取る。
Bazaar の品目は Hypixel の公開 API（api.hypixel.net、キー不要）から取る。
"""
import collections
import glob
import json
import os
import re
import sys
import urllib.request

ID = re.compile(r"^[A-Z0-9_]+$")
SLOTS = [col + row for col in "ABC" for row in "123"]
CODES = re.compile(r"§.")


def strip_codes(text):
    return CODES.sub("", text or "").strip()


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


def load_items(items_dir):
    """(ID, レシピの一覧, 表示名) を返す。"""
    items = []
    for path in sorted(glob.glob(os.path.join(items_dir, "*.json"))):
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
        output = data.get("internalname") or os.path.splitext(os.path.basename(path))[0]
        items.append((output, data.get("recipes") or [], strip_codes(data.get("displayname"))))
    return items


def main():
    items_dir, out_path = sys.argv[1], sys.argv[2]
    bazaar = bazaar_ids()
    items = load_items(items_dir)
    name_count = collections.Counter(name for _, _, name in items if name)
    seen = set()
    rows = []
    for output, recipes, name in items:
        for rec in recipes:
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
            if bad or not ingredients or output in ingredients:
                continue
            if not all(i in bazaar for i in ingredients):
                continue
            if output in bazaar:
                sell = "bazaar"
            else:
                # AH 向け: 名前で照合できるものだけ
                if ";" in output or not name or "{" in name or "[" in name:
                    continue
                if name == "Enchanted Book" or name_count[name] != 1:
                    continue
                sell = "ah"
            count = int(rec.get("count", 1) or 1)
            key = (output, count, tuple(sorted(ingredients.items())), sell)
            if key in seen:
                continue
            seen.add(key)
            rows.append({
                "output": output,
                "count": count,
                "ingredients": dict(sorted(ingredients.items())),
                "sell": sell,
                "outputName": name,
            })
    rows.sort(key=lambda r: (r["sell"], r["output"], json.dumps(r["ingredients"], sort_keys=True)))
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(rows, f, ensure_ascii=False, indent=1)
        f.write("\n")
    by = collections.Counter(r["sell"] for r in rows)
    print(f"{len(rows)} recipes written to {out_path} (bazaar {by['bazaar']}, ah {by['ah']})")


if __name__ == "__main__":
    main()
