#!/usr/bin/env python3
"""生成字典资产清单 assets/builtin/MANIFEST.json（2026-12-05）。

为什么需要它
------------
审计发现字典资产没有任何机器可读的清单：
  · 每本字典的来源只在 BuiltinDicts.PROVENANCE 里以字符串散落；
  · 条目数与真实内容不符（02 声明「纯数字」实际 99% 不是数字）；
  · 升级 / 回滚时无法回答「这个版本到底带了哪些字典、什么哈希」。

本脚本把「文件 + 哈希 + 条目数 + 来源 + 状态 + 形态分布」写成 JSON，
随 APK 一起分发，也作为回滚依据。

用法
----
    python3 tools/gen-dict-manifest.py [--check]

--check 模式只校验现有 MANIFEST.json 与磁盘文件是否一致，不写文件（门禁用）。
"""
import hashlib
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets", "builtin")
OUT = os.path.join(ASSETS, "MANIFEST.json")
JAVA = os.path.join(ROOT, "app", "src", "main", "java", "io", "github",
                    "wlmosv_png", "wpaforge", "audit", "BuiltinDicts.java")

# 参与口令尝试的字典（oui.txt 是厂商表，不是字典）
DICT_FILES = [
    "wpa_top62.txt", "weak.txt", "digits.txt", "top2025.txt", "cn_top.txt",
    "xato_top.txt", "wpa_top4800.txt", "alnum.txt",
    "rule_8digit.txt", "rule_10digit.txt", "rule_date.txt",
    "rule_phone_cn.txt", "rule_phone_local.txt",
]


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def load_lines(path):
    out = []
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            t = line.strip()
            if t and not t.startswith("#"):
                out.append(t)
    return out


def classify(line):
    """粗分类：与 DictCount / 审计报告同一套判据。"""
    if re.fullmatch(r"\d+", line):
        return "DIGITS_ONLY"
    if re.fullmatch(r"[a-z]+", line):
        return "DICTIONARY_WORD"
    if re.fullmatch(r"[A-Za-z]+", line):
        return "WORD_OTHER_CASE"
    if re.fullmatch(r"[A-Za-z]+\d+", line) or re.fullmatch(r"\d+[A-Za-z]+", line):
        return "WORD_SUFFIX"
    if re.fullmatch(r"[A-Za-z0-9]+", line):
        return "ALNUM_INTERLEAVED"
    return "HAS_SYMBOL"


def parse_items():
    """从 BuiltinDicts.java 抽出 asset / 中文名 / 档位 / 状态 / 声明条数。"""
    with open(JAVA, encoding="utf-8") as f:
        src = f.read()
    items = {}
    blocks = src.split("ITEMS.add(new Item(")
    for b in blocks[1:]:
        m = re.search(r'"([a-z0-9_]+\.txt)"', b)
        if not m:
            continue
        asset = m.group(1)
        # 只取**这一个** Item 构造器的参数范围：从 asset 名开始到第一个 ");" 为止。
        # 不这样做会把后面 release() 里的 Status.ARCHIVED 误判成本项的状态
        # （rule_phone_local 就被误标过一次）。
        end = b.find(");")
        scope = b[:end] if end > 0 else b
        zh = re.search(r'"([^"]*\.txt)"', scope)
        tier = re.search(r"(TIER_CORE|TIER_EXT|TIER_BRUTE)", scope)
        status = re.search(r"Status\.(ACTIVE|TEMPLATE|QUARANTINED|ARCHIVED)", scope)
        entries = re.findall(r",\s*(\d+)\s*$", scope.strip()) or \
                  re.findall(r",\s*(\d+)\s*\n?\s*$", scope.strip())
        if not entries:
            entries = re.findall(r"(\d+)\s*$", scope.strip())
        items[asset] = {
            "asset": asset,
            "nameZh": zh.group(1) if zh else asset,
            "tier": tier.group(1) if tier else "TIER_CORE",
            "status": status.group(1) if status else "ACTIVE",
            "declaredEntries": int(entries[-1]) if entries else 0,
        }
    return items


def build():
    items = parse_items()
    version = {}
    vfile = os.path.join(ROOT, "build-version.properties")
    if os.path.isfile(vfile):
        for line in open(vfile, encoding="utf-8"):
            if "=" in line and not line.strip().startswith("#"):
                k, v = line.strip().split("=", 1)
                version[k] = v

    dicts = []
    for name in DICT_FILES:
        path = os.path.join(ASSETS, name)
        if not os.path.isfile(path):
            continue
        lines = load_lines(path)
        shapes = {}
        for ln in lines:
            k = classify(ln)
            shapes[k] = shapes.get(k, 0) + 1
        meta = items.get(name, {})
        dicts.append({
            "asset": name,
            "nameZh": meta.get("nameZh", name),
            "sha256": sha256(path),
            "sizeBytes": os.path.getsize(path),
            "recordLines": len(lines),
            "declaredEntries": meta.get("declaredEntries", 0),
            "tier": meta.get("tier", ""),
            "status": meta.get("status", "ACTIVE"),
            "shapes": dict(shapes),
        })

    return {
        "formatVersion": 1,
        "generatedFor": version.get("version.name", "unknown"),
        "versionCode": version.get("version.code", "0"),
        "note": "本清单由 tools/gen-dict-manifest.py 生成；"
                "shapes 是按形态的粗分类，不等于「弱口令质量」。",
        "dicts": dicts,
    }


def main():
    check = "--check" in sys.argv
    data = build()
    text = json.dumps(data, ensure_ascii=False, indent=2, sort_keys=False) + "\n"

    if check:
        if not os.path.isfile(OUT):
            print("FAIL  MANIFEST.json 不存在，请先运行 tools/gen-dict-manifest.py")
            return 1
        cur = open(OUT, encoding="utf-8").read()
        if cur != text:
            print("FAIL  MANIFEST.json 与当前字典不一致（请重新生成并提交）")
            return 1
        # 逐个校验哈希
        for d in data["dicts"]:
            p = os.path.join(ASSETS, d["asset"])
            if sha256(p) != d["sha256"]:
                print("FAIL  哈希不符: " + d["asset"])
                return 1
        print("OK    MANIFEST.json 与 %d 本字典一致" % len(data["dicts"]))
        return 0

    with open(OUT, "w", encoding="utf-8") as f:
        f.write(text)
    print("已写出 %s（%d 本字典）" % (OUT, len(data["dicts"])))
    for d in data["dicts"]:
        print("  %-24s %-12s %-10s %s"
              % (d["asset"], d["status"], d["tier"], d["sha256"][:16]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
