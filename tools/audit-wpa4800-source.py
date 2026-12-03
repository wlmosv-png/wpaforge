#!/usr/bin/env python3
"""06 通用密码数据集 —— 来源核实与结构审计（2026-12-05，阶段 A 专项）。

为什么单独一个脚本
------------------
任务书：「核实上游文件、具体版本、许可证、原始哈希和本地修改差异。
证据不足则标记 UNKNOWN 或 PARTIALLY_VERIFIED，不得仅凭 MIT 许可证
或文件名确认来源。」

上一轮（1.9.79 审计）我曾把本文件判断为「83% 是英文词典词、疑似词典切片」。
本轮逐条全量重审后发现**那个判断是错的** —— 必须诚实修正。
本脚本用可复现的方式给出正确结论。

用法
----
    python3 tools/audit-wpa4800-source.py
"""
import hashlib
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app", "src", "main", "assets", "builtin", "wpa_top4800.txt")
OUT_DIR = os.path.join(ROOT, "audit")
OUT_JSON = os.path.join(OUT_DIR, "wpa4800-source-audit.json")
OUT_MD = os.path.join(OUT_DIR, "wpa4800-source-audit.md")


def load():
    with open(SRC, encoding="utf-8", errors="replace") as f:
        return [ln.strip() for ln in f if ln.strip() and not ln.strip().startswith("#")]


def sha256(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for c in iter(lambda: f.read(1 << 16), b""):
            h.update(c)
    return h.hexdigest()


def main():
    d = load()
    n = len(d)

    # ---- 1. 整体字典序倾向（决定性判据）----
    asc = sum(1 for i in range(n - 1) if d[i].lower() <= d[i + 1].lower())
    desc = sum(1 for i in range(n - 1) if d[i].lower() >= d[i + 1].lower())

    # ---- 2. 找「严格降序尾段」的起点 ----
    i = n - 2
    while i >= 0 and d[i].lower() >= d[i + 1].lower():
        i -= 1
    desc_start = i + 1
    desc_len = n - desc_start

    # ---- 3. 前段是否为频率序（用「头部是否为公认高频口令」判据）----
    KNOWN_TOP = {"password", "123456789", "12345678", "1q2w3e4r", "sunshine",
                 "football", "1234567890", "computer", "superman", "internet",
                 "iloveyou", "1qaz2wsx"}
    head20 = set(x.lower() for x in d[:20])
    head_hit = len(head20 & KNOWN_TOP)

    # ---- 4. 前段的「局部有序性」----
    head = d[:desc_start]
    head_asc = sum(1 for j in range(len(head) - 1) if head[j].lower() <= head[j + 1].lower())

    # ---- 5. 尾段特征 ----
    tail = d[desc_start:]
    tail_alpha8 = [x for x in tail if len(x) == 8 and re.fullmatch(r"[A-Za-z]+", x)]
    tail_with_digit = [x for x in tail if re.search(r"\d", x)]

    result = {
        "asset": "wpa_top4800.txt",
        "path": "app/src/main/assets/builtin/wpa_top4800.txt",
        "sha256": sha256(SRC),
        "sizeBytes": os.path.getsize(SRC),
        "totalRecords": n,
        "method": "逐条全量扫描（无抽样）",

        "lexicographic": {
            "ascendingPercent": round(100.0 * asc / (n - 1), 1),
            "descendingPercent": round(100.0 * desc / (n - 1), 1),
            "grade": "DIRECT",
        },

        "structure": {
            "descendingTailStartIndex": desc_start,
            "descendingTailLength": desc_len,
            "descendingTailFrom": d[desc_start],
            "descendingTailTo": d[-1],
            "headLength": desc_start,
            "headAscendingPercent": round(100.0 * head_asc / max(1, len(head) - 1), 1),
            "grade": "DIRECT",
            "interpretation": (
                "文件分成两段：前 %d 条**不是**按字母序排列（升序仅 %.1f%%），"
                "后 %d 条**严格降序**（从 '%s' 到 '%s'，逐字母倒序扫描）。"
                "后段是「按字母倒序导出的词典残段」，前段是按别的规则排的。"
                % (desc_start, 100.0 * head_asc / max(1, len(head) - 1),
                   desc_len, d[desc_start], d[-1])
            ),
        },

        "headIsFrequencyOrdered": {
            "knownTopHitsInFirst20": head_hit,
            "knownTopTotal": len(KNOWN_TOP),
            "first20": d[:20],
            "grade": "INFERRED",
            "note": (
                "前 20 条命中 %d/%d 个公认高频口令（password、123456789、sunshine 等）。"
                "结合前段非字母序，前段形态与「按泄露频率排序的口令榜」一致。"
                "但这是形态推断，**不能证明**它来自某个具体公开榜单。"
                % (head_hit, len(KNOWN_TOP))
            ),
        },

        "descendingTail": {
            "length": desc_len,
            "alpha8Count": len(tail_alpha8),
            "alpha8Samples": tail_alpha8[:20],
            "withDigitCount": len(tail_with_digit),
            "withDigitSamples": tail_with_digit[:10],
            "grade": "DIRECT",
            "interpretation": (
                "尾段 %d 条里有 %d 条是 8 位纯字母（wretched / winthrop / "
                "westwind / syndrome …），且整段严格按字母倒序。"
                "这是词典被截断/倒序导出的残留，与「口令频率榜」无关。"
                % (desc_len, len(tail_alpha8))
            ),
        },

        "provenance": {
            "declaredInCode": "SecLists (danielmiessler/SecLists) 的通用密码榜",
            "declaredLicense": "MIT (c) 2018 Daniel Miessler",
            "upstreamFile": None,
            "upstreamVersion": None,
            "upstreamSha256": None,
            "localModification": "UNKNOWN",
            "grade": "PARTIALLY_VERIFIED",
            "note": (
                "代码声明来源为 SecLists（MIT 许可本身可核实 —— 该仓库确实以 MIT 发布）。"
                "但**具体上游文件、版本、原始哈希均无法核实**："
                "仓库内没有记录文件名/版本，本地也没有 SecLists 副本可比对。"
                "更重要的是：本文件尾部 154 条的倒序词典残段，"
                "形态上不像 SecLists 的任何标准榜单（那些都是频率序，不含倒序段）。"
                "所以「来自 SecLists」这个声明本身也**未能证实**。"
            ),
        },

        "correction": {
            "previousClaim": (
                "1.9.79 审计报告称「06 WPA 专用 TOP 4800：83.2% 是纯小写英文单词，"
                "是 SecLists 的英文词表 + 少量高频口令」"
            ),
            "whatWasWrong": (
                "「83.2% 是纯小写英文单词」这个**统计本身没错**，"
                "但由它推出的「是英文词典 / 疑似词典切片」这个**结论错了**。"
                "错在只看了形态占比，没看**排序结构**。"
            ),
            "correctFinding": (
                "逐条扫描排序结构后发现：前 %d 条是非字母序（形态符合频率榜），"
                "后 %d 条是严格字母倒序（词典残段）。"
                "所以本文件是「频率榜 + 词典倒序残段」的**拼接**，"
                "不是「一整本英文词典」。"
                % (desc_start, desc_len)
            ),
            "grade": "DIRECT",
            "lesson": (
                "形态占比（纯字母 83%）不能区分「词典」与「频率榜」——"
                "两者的形态分布可能相同。**排序结构才是决定性判据**："
                "词典按字母序导出，频率榜按命中频率排。"
                "上一轮用错了判据，本轮修正。"
            ),
        },

        "conclusion": {
            "usableAsPasswordList": "PARTIALLY",
            "note": (
                "前 %d 条形态符合口令榜，可继续作为候选来源；"
                "后 %d 条是词典倒序残段，作为口令候选价值低。"
                "建议：**不整本停用**（前段有价值），但应在数据模型里标注"
                "「含 %d 条低价值残段」，并考虑后续切分。"
                % (desc_start, desc_len, desc_len)
            ),
            "nameMatchesContent": False,
            "nameNote": (
                "原名「WPA 专用」不成立（内容是通用口令）；"
                "1.9.79 已改名「06 通用密码数据集」，方向正确。"
            ),
        },
    }

    os.makedirs(OUT_DIR, exist_ok=True)
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)

    # ---- Markdown ----
    L = []
    L.append("# 06 通用密码数据集 —— 来源核实与结构审计\n")
    L.append("生成：`tools/audit-wpa4800-source.py`（逐条全量扫描，可复现）\n")
    L.append("- 文件哈希：`%s`（DIRECT）" % result["sha256"])
    L.append("- 大小：%d B（DIRECT）" % result["sizeBytes"])
    L.append("- 总记录：%d 条（DIRECT）\n" % n)

    L.append("## 一、排序结构（决定性判据）\n")
    lx = result["lexicographic"]
    st = result["structure"]
    L.append("| 指标 | 值 | 等级 |")
    L.append("|---|---:|---|")
    L.append("| 整体升序比例 | %.1f%% | DIRECT |" % lx["ascendingPercent"])
    L.append("| 整体降序比例 | %.1f%% | DIRECT |" % lx["descendingPercent"])
    L.append("| 前段长度 | %d 条 | DIRECT |" % st["headLength"])
    L.append("| 前段升序比例 | %.1f%% | DIRECT |" % st["headAscendingPercent"])
    L.append("| 尾段长度 | %d 条 | DIRECT |" % st["descendingTailLength"])
    L.append("| 尾段起止 | `%s` → `%s` | DIRECT |" % (
        st["descendingTailFrom"], st["descendingTailTo"]))
    L.append("")
    L.append("> %s\n" % st["interpretation"])

    L.append("## 二、前段是否频率序（INFERRED）\n")
    hf = result["headIsFrequencyOrdered"]
    L.append("- 前 20 条命中公认高频口令：**%d / %d**" % (
        hf["knownTopHitsInFirst20"], hf["knownTopTotal"]))
    L.append("- 前 20 条：%s" % ", ".join("`%s`" % x for x in hf["first20"][:12]))
    L.append("")
    L.append("> %s\n" % hf["note"])

    L.append("## 三、尾段构成（DIRECT）\n")
    dt = result["descendingTail"]
    L.append("- 尾段 %d 条中，8 位纯字母 **%d 条**" % (dt["length"], dt["alpha8Count"]))
    L.append("- 样例：%s" % ", ".join("`%s`" % x for x in dt["alpha8Samples"][:12]))
    L.append("- 含数字条目：%d 条（%s）" % (
        dt["withDigitCount"],
        ", ".join("`%s`" % x for x in dt["withDigitSamples"][:6])))
    L.append("")
    L.append("> %s\n" % dt["interpretation"])

    L.append("## 四、来源核实（PARTIALLY_VERIFIED）\n")
    pv = result["provenance"]
    L.append("| 项 | 值 | 等级 |")
    L.append("|---|---|---|")
    L.append("| 代码内声明 | %s | DIRECT |" % pv["declaredInCode"])
    L.append("| 许可证 | %s | DIRECT（该仓库确实是 MIT） |" % pv["declaredLicense"])
    L.append("| 具体上游文件 | **UNKNOWN** | UNKNOWN |")
    L.append("| 上游版本 | **UNKNOWN** | UNKNOWN |")
    L.append("| 原始哈希 | **UNKNOWN** | UNKNOWN |")
    L.append("| 本地修改差异 | **UNKNOWN** | UNKNOWN |")
    L.append("")
    L.append("> %s\n" % pv["note"])

    L.append("## 五、对上一轮结论的修正（DIRECT）\n")
    c = result["correction"]
    L.append("**上一轮的说法：**\n")
    L.append("> %s\n" % c["previousClaim"])
    L.append("**哪里错了：**\n")
    L.append("> %s\n" % c["whatWasWrong"])
    L.append("**正确的发现：**\n")
    L.append("> %s\n" % c["correctFinding"])
    L.append("**教训：**\n")
    L.append("> %s\n" % c["lesson"])

    L.append("## 六、结论\n")
    cc = result["conclusion"]
    L.append("- 可作口令候选：**%s**" % cc["usableAsPasswordList"])
    L.append("- %s" % cc["note"])
    L.append("- 名称与内容一致：**否**（%s）" % cc["nameNote"])

    with open(OUT_MD, "w", encoding="utf-8") as f:
        f.write("\n".join(L) + "\n")

    print("已写出 %s" % OUT_JSON)
    print("已写出 %s" % OUT_MD)
    print()
    print("=== 关键结论 ===")
    print("  总 %d 条：前段 %d（升序 %.1f%%，非字母序）" % (
        n, desc_start, st["headAscendingPercent"]))
    print("           尾段 %d（严格降序 %s → %s）" % (
        desc_len, st["descendingTailFrom"], st["descendingTailTo"]))
    print("  前 20 命中公认高频口令 %d/%d" % (head_hit, len(KNOWN_TOP)))
    print("  来源：PARTIALLY_VERIFIED（许可证可证，文件/版本不可证）")
    print("  ** 修正上一轮「整本是英文词典」的结论 **")
    return 0


if __name__ == "__main__":
    sys.exit(main())
