#!/usr/bin/env python3
"""版本追溯门禁（2026-12-05）。

检查三件事：
  1. build-version.properties 存在且 version.name / version.code 有效；
  2. CHANGELOG.md 有对应的 `## [x.y.z]` 段；
  3. assets/builtin/MANIFEST.json 与当前字典一致（委托 gen-dict-manifest.py --check）。

为什么需要
----------
1.9.71 ~ 1.9.78 这 8 个版本没有任何 tag、没有 CHANGELOG、版本号未入库 ——
「设备装 1.9.78」与「仓库说 1.9.70」同时成立，无法追溯。
本门禁让「版本号提升但没写 CHANGELOG」直接判红。

用法
----
    python3 tools/check-changelog.py
"""
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
VFILE = os.path.join(ROOT, "build-version.properties")
CHLOG = os.path.join(ROOT, "CHANGELOG.md")


def read_version():
    if not os.path.isfile(VFILE):
        return None
    v = {}
    with open(VFILE, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, val = line.split("=", 1)
            v[k.strip()] = val.strip()
    return v


def main():
    fails = []

    v = read_version()
    if v is None:
        fails.append("缺少 build-version.properties")
    else:
        name = v.get("version.name", "")
        code = v.get("version.code", "")
        if not re.fullmatch(r"\d+\.\d+\.\d+", name):
            fails.append("version.name 格式不对: %r（应为 x.y.z）" % name)
        if not re.fullmatch(r"\d+", code):
            fails.append("version.code 不是整数: %r" % code)
        if not v.get("version.date"):
            fails.append("缺少 version.date")

    if not os.path.isfile(CHLOG):
        fails.append("缺少 CHANGELOG.md")
    elif v:
        name = v.get("version.name", "")
        text = open(CHLOG, encoding="utf-8").read()
        # 接受 ## [1.9.79] 或 ## [1.9.79] - 2026-12-05
        if not re.search(r"^##\s*\[" + re.escape(name) + r"\]", text, re.M):
            fails.append("CHANGELOG.md 缺少 `## [%s]` 段" % name)

    # 字典清单一致性
    gen = os.path.join(ROOT, "tools", "gen-dict-manifest.py")
    if os.path.isfile(gen):
        r = subprocess.run([sys.executable, gen, "--check"],
                           capture_output=True, text=True)
        print(r.stdout.rstrip())
        if r.returncode != 0:
            fails.append("字典清单不一致（见上）")
    else:
        fails.append("缺少 tools/gen-dict-manifest.py")

    if fails:
        print()
        for f in fails:
            print("FAIL  " + f)
        return 1

    print("OK    版本 %s (%s) · CHANGELOG 齐全 · 字典清单一致"
          % (v.get("version.name"), v.get("version.code")))
    return 0


if __name__ == "__main__":
    sys.exit(main())
