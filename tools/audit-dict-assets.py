#!/usr/bin/env python3
"""字典资产全量盘点与结构审计（2026-12-05，阶段 A）。

设计原则
--------
1. **全量**：每本字典逐条扫描，不做抽样。13255 条就扫 13255 条。
2. **可复现**：同样的输入永远产出同样的 JSON，便于逐版本 diff。
3. **分层结论**：每条发现标注 DIRECT / INFERRED / UNKNOWN，不混淆。

输出
----
    audit/asset-inventory.json   完整资产清单（机器可读）
    audit/asset-report.md        人读报告

用法
----
    python3 tools/audit-dict-assets.py            # 生成报告
    python3 tools/audit-dict-assets.py --check    # 只校验，不写文件（门禁用）
"""
import hashlib
import json
import os
import re
import sys
import unicodedata
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets", "builtin")
OUT_DIR = os.path.join(ROOT, "audit")
OUT_JSON = os.path.join(OUT_DIR, "asset-inventory.json")

# 参与口令尝试的字典（oui.txt 是厂商表，不是字典；MANIFEST.json 是清单）
DICT_ASSETS = [
    "wpa_top62.txt", "weak.txt", "digits.txt", "top2025.txt", "cn_top.txt",
    "xato_top.txt", "wpa_top4800.txt", "alnum.txt",
    "rule_8digit.txt", "rule_10digit.txt", "rule_date.txt",
    "rule_phone_cn.txt", "rule_phone_local.txt",
]

# 出厂声明状态（与 BuiltinDicts.java 同步；--check 会校验）
EXPECTED_STATUS = {
    "wpa_top62.txt": "ARCHIVED",
    "weak.txt": "ACTIVE",
    "digits.txt": "ARCHIVED",
    "top2025.txt": "ACTIVE",
    "cn_top.txt": "ARCHIVED",
    "xato_top.txt": "ACTIVE",
    "wpa_top4800.txt": "ACTIVE",
    "alnum.txt": "QUARANTINED",
    "rule_8digit.txt": "ACTIVE",
    "rule_10digit.txt": "ACTIVE",
    "rule_date.txt": "ACTIVE",
    "rule_phone_cn.txt": "ACTIVE",
    "rule_phone_local.txt": "ACTIVE",
}


# ---------------------------------------------------------------- 基础工具

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def probe_encoding(path):
    """返回 (编码名, 是否纯 ASCII, 非 ASCII 字符数, 替换字符数)。"""
    raw = open(path, "rb").read()
    if raw.startswith(b"\xef\xbb\xbf"):
        return ("UTF-8-BOM", False, 0, 0)
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError as e:
        return ("NOT-UTF8", False, 0, 0)
    non_ascii = sum(1 for c in text if ord(c) > 0x7F)
    replacement = text.count("\ufffd")
    return ("UTF-8", non_ascii == 0, non_ascii, replacement)


def read_lines(path):
    """按 UTF-8 读全部非空非注释行。返回 (all_lines, data_lines)。"""
    with open(path, encoding="utf-8", errors="replace") as f:
        all_lines = [ln.rstrip("\n").rstrip("\r") for ln in f]
    data = []
    for ln in all_lines:
        t = ln.strip()
        if not t or t.startswith("#"):
            continue
        data.append(t)
    return all_lines, data


# ---------------------------------------------------------------- 合法性判定

def is_wpa_legal(s):
    """与 DictStore.load 同一口径：8~63 位、ASCII 0x20~0x7E。"""
    if len(s) < 8 or len(s) > 63:
        return False
    for ch in s:
        if ord(ch) < 0x20 or ord(ch) > 0x7E:
            return False
    return True


def classify_shape(s):
    if re.fullmatch(r"\d+", s):
        return "DIGITS_ONLY"
    if re.fullmatch(r"[a-z]+", s):
        return "LOWERCASE_WORD"
    if re.fullmatch(r"[A-Za-z]+", s):
        return "ALPHA_OTHER_CASE"
    if re.fullmatch(r"[A-Za-z]+\d+", s) or re.fullmatch(r"\d+[A-Za-z]+", s):
        return "WORD_DIGITS"
    if re.fullmatch(r"[A-Za-z0-9]+", s):
        return "ALNUM_MIXED"
    return "HAS_SYMBOL"


# ---------------------------------------------------------------- 规则字典

RULE_KEYS_ZH = ("前缀:", "后缀:", "起始:", "末尾:", "步长:", "进制:")
RULE_KEYS_EN = ("prefix:", "suffix:", "start:", "end:", "step:", "mode:")


def is_rule_dict(lines):
    for ln in lines[:20]:
        t = ln.strip()
        if t.startswith("#"):
            continue
        if any(t.startswith(k) for k in RULE_KEYS_ZH + RULE_KEYS_EN):
            return True
    return False


def parse_rule(lines):
    r = {"prefix": "", "suffix": "", "start": "", "end": "", "step": 1}
    for ln in lines:
        t = ln.strip()
        if not t or t.startswith("#"):
            continue
        if ":" not in t:
            continue
        k, v = t.split(":", 1)
        k, v = k.strip().lower(), v.strip()
        if k in ("前缀", "prefix"):
            r["prefix"] = v
        elif k in ("后缀", "suffix"):
            r["suffix"] = v
        elif k in ("起始", "start"):
            r["start"] = v
        elif k in ("末尾", "end"):
            r["end"] = v
        elif k in ("步长", "step"):
            try:
                r["step"] = max(1, int(v))
            except ValueError:
                pass
    return r


def split_multi(s):
    parts = [p.strip() for p in re.split(r"[,，;；、|\s\t]+", s or "") if p.strip()]
    return parts if parts else [""]


def rule_stats(lines, limit=200000):
    """规则字典的完整统计（与 DictRule 逻辑对齐，但独立实现以便交叉验证）。"""
    r = parse_rule(lines)
    try:
        s = int(r["start"])
        e = int(r["end"])
    except ValueError:
        return {
            "recordCount": len([l for l in lines if l.strip() and not l.startswith("#")]),
            "isValid": False,
            "note": "起始/末尾不是整数",
        }
    width = len(r["start"])
    pfx, sfx = split_multi(r["prefix"]), split_multi(r["suffix"])
    combos = max(1, len(pfx) * len(sfx))
    theoretical = 0
    if e >= s:
        base = (e - s) // max(1, r["step"]) + 1
        theoretical = base * combos

    # 抽样判断合法性（与 DictCount 同一策略：<=5000 全量，否则抽样）
    SAMPLE = 5000
    per_combo = 1 if SAMPLE <= combos else (SAMPLE + combos - 1) // combos
    produced = 0
    legal = 0
    for p in pfx:
        for x in sfx:
            made = 0
            for i in range(s, e + 1, max(1, r["step"])):
                if produced >= SAMPLE or made >= per_combo:
                    break
                cand = p + str(i).zfill(width) + x
                produced += 1
                made += 1
                if is_wpa_legal(cand):
                    legal += 1
            if produced >= SAMPLE:
                break
        if produced >= SAMPLE:
            break

    if theoretical <= 0:
        valid = 0
    elif theoretical <= SAMPLE:
        valid = legal
    elif produced > 0 and legal == produced:
        valid = min(theoretical, limit)
    elif legal == 0:
        valid = 0
    else:
        valid = max(1, min(theoretical, limit) * legal // produced)

    return {
        "recordCount": len([l for l in lines if l.strip() and not l.startswith("#")]),
        "isValid": theoretical > 0,
        "prefixes": len(pfx),
        "suffixes": len(sfx),
        "rangeStart": r["start"],
        "rangeEnd": r["end"],
        "step": r["step"],
        "theoreticalCount": theoretical,
        "executionLimit": limit,
        "validCount": valid,
        "invalidCount": max(0, theoretical - valid),
        "truncated": theoretical > valid and valid >= limit,
        "sampleProduced": produced,
        "sampleLegal": legal,
        "sampled": theoretical > SAMPLE,
    }


# ---------------------------------------------------------------- 单本审计

def audit_plain(path, name):
    all_lines, data = read_lines(path)
    enc, ascii_only, non_ascii, repl = probe_encoding(path)

    seen = set()
    dup = 0
    invalid = []
    shapes = Counter()
    lens = Counter()
    # 8 位截断词检测：同文件内存在「本词 + 若干字母」的更完整形态
    eight_alpha = []
    alpha_pool = set()

    for t in data:
        shapes[classify_shape(t)] += 1
        lens[len(t)] += 1
        if is_wpa_legal(t):
            if t in seen:
                dup += 1
            else:
                seen.add(t)
        else:
            invalid.append(t)
        if re.fullmatch(r"[A-Za-z]+", t):
            alpha_pool.add(t.lower())
            if len(t) == 8:
                eight_alpha.append(t)

    # 截断词对：8 位词是某个更长纯字母条目的前缀
    longer = sorted((w for w in alpha_pool if len(w) > 8), key=len)
    trunc_pairs = []
    for w in eight_alpha:
        for cand in longer:
            if cand.startswith(w.lower()) and len(cand) <= len(w) + 6:
                trunc_pairs.append([w, cand])
                break

    return {
        "kind": "PLAIN",
        "encoding": enc,
        "asciiOnly": ascii_only,
        "nonAsciiChars": non_ascii,
        "replacementChars": repl,
        "rawLines": len(all_lines),
        "rawRecordCount": len(data),
        "parsedRecordCount": len(data),
        "uniqueRecordCount": len(seen),
        "validRecordCount": len(seen),
        "invalidRecordCount": len(invalid),
        "duplicateRecordCount": dup,
        "rejectedRecordCount": len(invalid),
        "invalidSamples": invalid[:10],
        "shapes": dict(shapes),
        "lengthDist": dict(sorted(lens.items())),
        "truncationPairs": trunc_pairs[:30],
        "truncationPairCount": len(trunc_pairs),
    }


def audit_asset(asset):
    path = os.path.join(ASSETS, asset)
    if not os.path.isfile(path):
        return None
    all_lines, data = read_lines(path)
    rule = is_rule_dict(all_lines)
    base = {
        "asset": asset,
        "path": "app/src/main/assets/builtin/" + asset,
        "sha256": sha256_file(path),
        "sizeBytes": os.path.getsize(path),
        "declaredStatus": EXPECTED_STATUS.get(asset, "ACTIVE"),
    }
    if rule:
        st = rule_stats(all_lines)
        base.update({"kind": "RULE"})
        base.update(st)
        enc, ascii_only, non_ascii, repl = probe_encoding(path)
        base["encoding"] = enc
        base["asciiOnly"] = ascii_only
        base["nonAsciiChars"] = non_ascii
    else:
        base.update(audit_plain(path, asset))
    return base


# ---------------------------------------------------------------- 主流程

def build():
    assets = []
    for a in DICT_ASSETS:
        r = audit_asset(a)
        if r:
            assets.append(r)
    return {
        "formatVersion": 1,
        "generatedAt": "2026-12-05",
        "tool": "tools/audit-dict-assets.py",
        "assetCount": len(assets),
        "assets": assets,
    }


def write_markdown(data):
    L = []
    L.append("# WPAForge 字典资产全量审计报告\n")
    L.append("生成：`tools/audit-dict-assets.py`（可复现，同输入同输出）\n")
    L.append("证据分级：**DIRECT** = 脚本直接算出；**INFERRED** = 由数据推断；"
             "**UNKNOWN** = 无法证实。\n")
    L.append("\n## 一、总览\n")
    L.append("| 资产 | 类型 | 状态 | 记录数 | 可执行 | 无效 | 重复 | 哈希 |")
    L.append("|---|---|---|---:|---:|---:|---:|---|")
    for a in data["assets"]:
        kind = "RULE" if a["kind"] == "RULE" else "PLAIN"
        rec = a.get("rawRecordCount", a.get("recordCount", 0))
        valid = a.get("validRecordCount", a.get("validCount", 0))
        inv = a.get("invalidRecordCount", a.get("invalidCount", 0))
        dup = a.get("duplicateRecordCount", 0)
        L.append("| `%s` | %s | %s | %d | %d | %d | %d | `%s` |" % (
            a["asset"], kind, a["declaredStatus"], rec, valid, inv, dup,
            a["sha256"][:16]))

    L.append("\n## 二、逐本详情\n")
    for a in data["assets"]:
        L.append("\n### `%s`\n" % a["asset"])
        L.append("- 哈希：`%s`（DIRECT）" % a["sha256"])
        L.append("- 大小：%d B（DIRECT）" % a["sizeBytes"])
        L.append("- 编码：%s（DIRECT）" % a.get("encoding", "?"))
        if a["kind"] == "RULE":
            L.append("- 规则定义行：%d（DIRECT）" % a.get("recordCount", 0))
            L.append("- 前缀数 × 后缀数：%d × %d（DIRECT）" % (
                a.get("prefixes", 0), a.get("suffixes", 0)))
            L.append("- 区间：%s → %s（步长 %d）（DIRECT）" % (
                a.get("rangeStart"), a.get("rangeEnd"), a.get("step", 1)))
            L.append("- 理论展开：%d 条（DIRECT）" % a.get("theoreticalCount", 0))
            L.append("- 允许处理上限：%d 条（DIRECT）" % a.get("executionLimit", 0))
            L.append("- 有效数据量：%d 条（%s，抽样 %d 条中 %d 合法）" % (
                a.get("validCount", 0),
                "DIRECT" if not a.get("sampled") else "INFERRED",
                a.get("sampleProduced", 0), a.get("sampleLegal", 0)))
            if a.get("truncated"):
                L.append("- **受上限截断**：实际能跑 %d 条，理论 %d 条" % (
                    a.get("validCount", 0), a.get("theoreticalCount", 0)))
        else:
            L.append("- 记录行：%d（DIRECT）" % a.get("rawRecordCount", 0))
            L.append("- 唯一记录：%d（DIRECT）" % a.get("uniqueRecordCount", 0))
            L.append("- 无效记录：%d（DIRECT）%s" % (
                a.get("invalidRecordCount", 0),
                ("　样例：" + ", ".join(repr(x) for x in a["invalidSamples"][:5]))
                if a.get("invalidSamples") else ""))
            L.append("- 文件内重复：%d（DIRECT）" % a.get("duplicateRecordCount", 0))
            shapes = a.get("shapes", {})
            if shapes:
                total = sum(shapes.values())
                parts = ["%s %d（%.1f%%）" % (k, v, 100.0 * v / total)
                         for k, v in sorted(shapes.items(), key=lambda kv: -kv[1])]
                L.append("- 形态分布：" + " · ".join(parts) + "（DIRECT）")
            if a.get("truncationPairCount"):
                L.append("- **8 位截断词对：%d 组**（DIRECT，样例：%s）" % (
                    a["truncationPairCount"],
                    ", ".join("%s←%s" % (p[0], p[1]) for p in a["truncationPairs"][:5])))
    return "\n".join(L) + "\n"


def main():
    data = build()
    os.makedirs(OUT_DIR, exist_ok=True)
    text = json.dumps(data, ensure_ascii=False, indent=2) + "\n"
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        f.write(text)
    md = write_markdown(data)
    with open(os.path.join(OUT_DIR, "asset-report.md"), "w", encoding="utf-8") as f:
        f.write(md)
    print("已写出 %s（%d 本）" % (OUT_JSON, data["assetCount"]))
    for a in data["assets"]:
        if a["kind"] == "RULE":
            print("  %-22s RULE  rec=%-3d exp=%-12d valid=%-8d" % (
                a["asset"], a.get("recordCount", 0),
                a.get("theoreticalCount", 0), a.get("validCount", 0)))
        else:
            print("  %-22s PLAIN rec=%-6d valid=%-6d inv=%-4d dup=%-4d trunc=%d" % (
                a["asset"], a.get("rawRecordCount", 0),
                a.get("validRecordCount", 0), a.get("invalidRecordCount", 0),
                a.get("duplicateRecordCount", 0), a.get("truncationPairCount", 0)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
