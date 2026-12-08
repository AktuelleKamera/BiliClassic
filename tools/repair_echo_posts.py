#!/usr/bin/env python3
"""Build a repaired echo posts store from the standard JSON and server backup.

Policy: use the standard echo JSON as the canonical archive; retain server
records submitted on/after 2026-11-18 (Asia/Shanghai), removing exact duplicate
records by type/content/sign/model/date. The output keeps the PHP exit guard.
"""

import argparse
import collections
import datetime
import io
import json
import os
import re


CUTOFF = int((datetime.datetime(2026, 11, 18) - datetime.datetime(1970, 1, 1)).total_seconds() - 8 * 3600)


def read_store(path):
    with io.open(path, "r", encoding="utf-8-sig") as source:
        raw = source.read()
    if raw.startswith("<?php exit; ?>"):
        raw = raw.split("\n", 1)[1]
    data = json.loads(raw)
    if not isinstance(data, list):
        raise ValueError("Expected a JSON array in " + path)
    return data


def clean_line_endings(value):
    return value.replace("\r\n", "\n").replace("\r", "\n")


def normalize_model(value):
    value = str(value or "")
    value = re.sub(r"^\s*HUAWEI\s*", "华为", value, count=1, flags=re.IGNORECASE)
    value = re.sub(r"^\s*samsung\s*", "三星", value, count=1, flags=re.IGNORECASE)
    return value


def duplicate_key(post):
    # id, timestamp and moderation state are metadata, not submitted content.
    return tuple(clean_line_endings(str(post.get(key, ""))) for key in
                 ("type", "content", "sign", "model", "date"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("server_backup", help="Downloaded biliclassic_echo_posts.php")
    parser.add_argument("standard_json", help="Canonical api/echo.json")
    parser.add_argument("output", help="Output repaired PHP data file")
    args = parser.parse_args()

    online = read_store(args.server_backup)
    with io.open(args.standard_json, "r", encoding="utf-8-sig") as source:
        standard = json.load(source)
    if not isinstance(standard, list):
        raise ValueError("Expected a JSON array in standard echo file")

    canonical = []
    seen = set()
    local_duplicates = 0
    normalized_models = 0
    for row in reversed(standard):
        original_model = str(row.get("device") or "")
        normalized_model = normalize_model(original_model)
        if normalized_model != original_model:
            normalized_models += 1
        item = {
            "id": 0,
            "content": clean_line_endings(str(row.get("text", ""))),
            "sign": str(row.get("author") or "匿名"),
            "model": normalized_model,
            "date": str(row.get("time") or ""),
            "time": 0,
            "type": "echo",
            "ok": 1,
        }
        key = duplicate_key(item)
        if key in seen:
            local_duplicates += 1
            continue
        seen.add(key)
        item["id"] = len(canonical) + 1
        canonical.append(item)

    retained = [row for row in online
                if int(row.get("time", 0) or 0) >= CUTOFF]
    retained.sort(key=lambda row: (int(row.get("time", 0) or 0),
                                   int(row.get("id", 0) or 0)))
    retained_unique = []
    duplicates = 0
    for row in retained:
        item = dict(row)
        item["type"] = item.get("type") or "echo"
        original_model = str(item.get("model", "") or "")
        item["model"] = normalize_model(original_model)
        if item["model"] != original_model:
            normalized_models += 1
        key = duplicate_key(item)
        if key in seen:
            duplicates += 1
            continue
        seen.add(key)
        item["id"] = len(canonical) + len(retained_unique) + 1
        item.setdefault("ok", 1)
        retained_unique.append(item)

    result = canonical + retained_unique
    os.makedirs(os.path.dirname(os.path.abspath(args.output)), exist_ok=True)
    with io.open(args.output, "w", encoding="utf-8", newline="\n") as target:
        target.write("<?php exit; ?>\n")
        target.write(json.dumps(result, ensure_ascii=False, separators=(",", ":")))

    print("server records: %d" % len(online))
    print("server before cutoff replaced by standard: %d" % (len(online) - len(retained)))
    print("standard canonical records: %d" % len(canonical))
    print("duplicates removed from standard after model normalization: %d" % local_duplicates)
    print("model brand prefixes normalized: %d" % normalized_models)
    print("server records on/after cutoff: %d" % len(retained))
    print("exact duplicates removed from retained records: %d" % duplicates)
    print("retained server records: %d" % len(retained_unique))
    print("repaired total: %d" % len(result))
    print("output: " + os.path.abspath(args.output))


if __name__ == "__main__":
    main()
