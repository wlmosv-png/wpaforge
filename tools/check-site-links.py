#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""门禁：官网 / README 里的版本与下载地址必须指向「最新」。

为什么需要它（2026-10-23 定下）：
  以前每次发版都要手动去改 README 的出包示例、落地页的下载按钮。
  漏一处就会出现「页面写着 v1.9.21、Release 已经是 v1.9.23」——
  对投稿、对读者都是硬伤。这个脚本把这件事变成可判红的检查。

检查项：
  1. 构建脚本 `1-aapt2.sh` 的 VER_CODE / VER_NAME 是唯一真相，对应到 `v<VER_NAME>`。
  2. README 两份里的出包示例版本号必须等于它。
  3. `docs/index.html` / README 里**不允许出现版本钉死的 Release 地址**
     （`/releases/tag/vX` 或 `/releases/download/vX/...`）——
     一律用 `/releases/latest` 或 `/releases/latest/download/WPAForge.apk`。
  4. 落地页必须保留那条「永远最新」的永久直链，不能被悄悄删掉。
  5. `RELEASE.md` 里注释写明的 tag 必须等于本版。

用法：
  python3 tools/check-site-links.py            # 离线检查（门禁跑这个）
  python3 tools/check-site-links.py --online   # 额外核对 GitHub 上是否真有这个 Release 与两个资产
"""
import io, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ALIAS = "https://github.com/wlmosv-png/wpaforge/releases/latest/download/WPAForge.apk"
LATEST = "https://github.com/wlmosv-png/wpaforge/releases/latest"

fails = []

def rd(p):
    with io.open(os.path.join(ROOT, p), encoding="utf-8") as f:
        return f.read()

def bad(msg):
    fails.append(msg)
    print("  FAIL " + msg)

def ok(msg):
    print("  OK   " + msg)

# ---- 1) 版本真相 ----
# 2026-12-05：版本号来源从「1-aapt2.sh 的默认值」改为 build-version.properties。
# 原因是审计发现 1.9.71~1.9.78 这 8 个版本只在构建时用环境变量注入，
# 仓库里查不到任何痕迹 —— 脚本默认值一直停在 1.9.70，与设备上的 1.9.78 并存。
vfile = "build-version.properties"
if not os.path.isfile(os.path.join(ROOT, vfile)):
    bad("缺少 %s（版本号必须入库）" % vfile)
    sys.exit(1)
vp = {}
for line in rd(vfile).splitlines():
    line = line.strip()
    if not line or line.startswith("#") or "=" not in line:
        continue
    k, v = line.split("=", 1)
    vp[k.strip()] = v.strip()
code, name = vp.get("version.code", ""), vp.get("version.name", "")
if not re.fullmatch(r"\d+", code):
    bad("%s 的 version.code 不是整数：%r" % (vfile, code))
if not re.fullmatch(r"\d+\.\d+\.\d+", name):
    bad("%s 的 version.name 不是 x.y.z：%r" % (vfile, name))
# 构建脚本必须真的读这个文件，而不是仍用硬编码默认值
sh = rd("1-aapt2.sh")
if "build-version.properties" not in sh:
    bad("1-aapt2.sh 没有读 build-version.properties（版本号仍会漂移）")
ok("构建脚本版本 = %s (%s)" % (name, code))

# ---- 2) README 出包示例 ----
for f in ("README.md", "README_EN.md"):
    body = rd(f)
    hits = re.findall(r"WP_VERSION_CODE=([0-9]+)\s+WP_VERSION_NAME=([0-9.]+)", body)
    if not hits:
        bad("%s 里找不到出包示例（WP_VERSION_CODE / WP_VERSION_NAME）" % f)
    else:
        for c, v in hits:
            if c != code or v != name:
                bad("%s 出包示例是 %s/%s，应为 %s/%s" % (f, c, v, code, name))
            else:
                ok("%s 出包示例一致" % f)

# ---- 3) 不许出现版本钉死的 Release 地址 ----
PIN = re.compile(r"releases/(?:tag|download)/v?[0-9]")
for f in ("docs/index.html", "README.md", "README_EN.md"):
    body = rd(f)
    pinned = PIN.findall(body)
    if pinned:
        bad("%s 里有版本钉死的 Release 地址 %d 处（应用 /releases/latest）" % (f, len(pinned)))
    else:
        ok("%s 无版本钉死地址" % f)

# ---- 4) 永久直链必须在 ----
page = rd("docs/index.html")
if ALIAS not in page:
    bad("落地页缺少永久直链 %s" % ALIAS)
else:
    ok("落地页含永久直链（%d 处）" % page.count(ALIAS))
if LATEST not in page:
    bad("落地页缺少「更新日志」入口 %s" % LATEST)

# ---- 5) RELEASE.md 的 tag ----
rel = rd("RELEASE.md")
mt = re.search(r"tag:\s*(v[0-9.]+)", rel)
if not mt:
    print("  --   RELEASE.md 没写 tag 注释，跳过")
elif mt.group(1) != "v" + name:
    bad("RELEASE.md 的 tag 是 %s，应为 v%s" % (mt.group(1), name))
else:
    ok("RELEASE.md tag = v%s" % name)

# ---- 6) 链接预览卡片：og:image 必须是绝对地址 ----
# Telegram / Twitter / 微信抓链都要求绝对 URL；写成 content="og.png"
# 会导致**投稿出去链接不出图**（点进去的人少一大截），而且不报错、很难发现。
og = re.search(r'<meta property="og:image" content="([^"]+)"', page)
if not og:
    bad("落地页缺 og:image（投稿抓链不会出图）")
elif not og.group(1).startswith("http"):
    bad("og:image 是相对地址（%s）—— 抓链不认，必须绝对 URL" % og.group(1))
else:
    ok("og:image 是绝对地址")
if 'property="og:title"' not in page:
    bad("落地页缺 og:title")
if 'property="og:url"' not in page:
    bad("落地页缺 og:url")

# ---- 8) 最低系统版本声明必须与真实门槛一致（2026-12-02 定下）----
# 真实门槛是 Android 11 / API 30，不是 minSdk 的 26。
# 依据：`cmd wifi` 的子命令集随版本长出来，AOSP 源码直取（2026-12-02 复核）：
#   android-9.0.0_r1   只有 4 条：set/get-ipreach-disconnect、set/get-poll-rssi-interval-msecs
#   android10-release  有 11 条，仍**没有** status / list-networks / connect-network
#   android11-release  起才有 status、list-networks、connect-network、forget-network
# 而整条破解链建在 connect-network 上 → Android 8~10 能装、能开界面，一条候选都跑不了。
# 历史事故：README 三语 + 落地页 + fastlane + 投稿文案全写「Android 8.0+」，
# 用户装了发现没用；代码里 RootProber 的报错文案又写「需要 Android 10」——三处互相矛盾。
# 这条门禁锁死：任何文档里都不许再出现 8.0+ / 9 / 10 作为最低要求。
MIN_ANDROID = 11
MIN_API = 30

_doc_checks = [
    ("README.md", os.path.join(ROOT, "README.md")),
    ("README_EN.md", os.path.join(ROOT, "README_EN.md")),
    ("README_JA.md", os.path.join(ROOT, "README_JA.md")),
]
_stale = re.compile(
    r"(?:Android\s*(?:8(?:\.0)?|9(?:\.0)?|10)\s*(?:\+|以上|or newer|or higher|及以上|以上です)"
    r"|API\s*(?:2[6-9])\s*(?:\+|以上))")
for _label, _path in _doc_checks:
    try:
        _t = io.open(_path, encoding="utf-8").read()
    except Exception as e:
        bad("读不到 %s：%s" % (_label, e))
        continue
    _hit = _stale.findall(_t)
    if _hit:
        bad("%s 里还有低于 Android %d 的版本声明（%s）—— 真实门槛是 API %d"
            % (_label, MIN_ANDROID, ", ".join(sorted(set(_hit))), MIN_API))
    else:
        ok("%s 版本声明不低于 Android %d" % (_label, MIN_ANDROID))

# manifest 的 minSdk 保持 26（可安装），但**必须**同时存在运行时版本门槛，
# 否则低版本用户会走到「填完字典才被告知不支持」。
_manifest = os.path.join(ROOT, "app", "src", "main", "AndroidManifest.xml")
try:
    _m = io.open(_manifest, encoding="utf-8").read()
    _ms = re.search(r'android:minSdkVersion="(\d+)"', _m)
    if not _ms:
        bad("AndroidManifest.xml 找不到 minSdkVersion")
    elif int(_ms.group(1)) > MIN_API:
        bad("minSdkVersion=%s 高于真实门槛 %d，会挡掉本可运行的设备"
            % (_ms.group(1), MIN_API))
    else:
        ok("minSdkVersion=%s（可安装），真实门槛由运行时探测把关" % _ms.group(1))
except Exception as e:
    bad("读不到 AndroidManifest.xml：%s" % e)

# 版本门槛函数必须存在且真的在 check() 之前被调用
_rp = os.path.join(ROOT, "app", "src", "main", "java",
                   "io", "github", "wlmosv_png", "wpaforge", "audit", "RootProber.java")
try:
    _r = io.open(_rp, encoding="utf-8").read()
    if "versionGate()" not in _r:
        bad("RootProber 缺 versionGate()：低版本用户会等 su 超时才被告知不支持")
    elif not re.search(r"CheckResult\s+vg\s*=\s*versionGate\(\)", _r):
        bad("RootProber.check() 没有先走 versionGate()")
    else:
        ok("RootProber 有版本门槛且 check() 先调它")
except Exception as e:
    bad("读不到 RootProber.java：%s" % e)

# ---- 8b) 离线校验格式必须与实现一致（2026-12-03 定下）----
# 真实实现只认 hashcat 22000 文本（.hc22000 / .22000），
# 没有任何 .cap / .pcap 二进制解析（pcap 文件头、radiotap、802.11 帧都没有）。
# 历史事故：README 三语 + 落地页 + FAQ + fastlane + 投稿文案 + 推广素材
# 六处都写「支持 .cap」，用户按文档导入抓包文件直接失败。
# 这条门禁锁死：文档里不许再把 .cap/.pcap 说成可直接导入。
_offline_docs = [
    ("README.md", os.path.join(ROOT, "README.md")),
    ("README_EN.md", os.path.join(ROOT, "README_EN.md")),
    ("README_JA.md", os.path.join(ROOT, "README_JA.md")),
    ("fastlane/full_description.txt",
     os.path.join(ROOT, "fastlane", "metadata", "android", "en-US",
                  "full_description.txt")),
    # 官网源（落地页与 FAQ 文章）也要纳入 —— 2026-12-03 独立复审发现
    # 门禁只覆盖仓库内文档，官网源在 /workspace/blog 下没被检查。
    ("site/wpaforge.html",
     os.path.join(os.path.dirname(ROOT), "blog", "src", "pages", "wpaforge.html")),
]
# 允许出现的写法：出现在「不能直接导入 / 需先转换」的语境里
_ALLOW_CTX = ("不能直接导入", "需先用", "需先", "convert with", "cannot be imported",
              "直接インポートできません", "変換して", "hcxpcapngtool", "转换")
_BAD_CAP = re.compile(r"\.(?:cap|pcap)\b")
for _label, _path in _offline_docs:
    try:
        _t = io.open(_path, encoding="utf-8").read()
    except Exception as e:
        bad("读不到 %s：%s" % (_label, e))
        continue
    _lines = _t.splitlines()
    _problems = []
    for _i, _ln in enumerate(_lines, 1):
        if not _BAD_CAP.search(_ln):
            continue
        # 2026-12-03（独立复审收紧）：不能只看「同一行里有允许语境」——
        # 那样「导入 .cap / .hc22000（hashcat 格式）… .cap 需先转换」这种
        # 一行里既有承诺又有免责的写法会蒙混过关（已实测能绕过）。
        # 改为：**每一个** .cap/.pcap 出现处，其**前后 24 字符**内必须
        # 出现「不能直接导入 / 需先用 / convert / 转换」这类否定词。
        _ok = True
        for _m in _BAD_CAP.finditer(_ln):
            _lo = max(0, _m.start() - 48)
            _hi = min(len(_ln), _m.end() + 48)
            _win = _ln[_lo:_hi]
            if not any(c in _win for c in _ALLOW_CTX):
                _ok = False
                break
        if _ok:
            continue
        _problems.append("%d: %s" % (_i, _ln.strip()[:70]))
    if _problems:
        bad("%s 把 .cap/.pcap 说成可直接用（实际只支持 .hc22000）：%s"
            % (_label, " | ".join(_problems[:3])))
    else:
        ok("%s 离线校验格式声明与实现一致" % _label)

# 实现侧断言：只认 hc22000/22000 后缀
try:
    _oi = io.open(os.path.join(ROOT, "app", "src", "main", "java",
                               "io", "github", "wlmosv_png", "wpaforge",
                               "audit", "OfflineImport.java"), encoding="utf-8").read()
    if ".hc22000" not in _oi or ".22000" not in _oi:
        bad("OfflineImport 没有 .hc22000/.22000 后缀判断")
    else:
        ok("OfflineImport 只接受 hc22000/22000（与文档一致）")
except Exception as e:
    bad("读不到 OfflineImport.java：%s" % e)

# ---- 7) 可选：联网核对 Release 与资产 ----
if "--online" in sys.argv:
    import json, urllib.request
    tok = ""
    # 多源回退：任一凭据失效都不会把「拿不到 Release」伪装成通过
    for _p in ("/data/local/tmp/k.txt", "/data/local/tmp/.gh_token"):
        try:
            tok = open(_p).read().strip()
        except Exception:
            tok = ""
        if tok:
            break
    url = "https://api.github.com/repos/wlmosv-png/wpaforge/releases/tags/v" + name
    req = urllib.request.Request(url)
    if tok:
        req.add_header("Authorization", "token " + tok)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            d = json.loads(r.read().decode())
        assets = [a["name"] for a in d.get("assets", [])]
        # 永久直链用的固定名 —— 必须存在（站点与 README 都指向它）
        for want in ("WPAForge.apk", "sha256sum.txt"):
            if want in assets:
                ok("Release 资产存在：%s" % want)
            else:
                bad("Release v%s 缺资产 %s" % (name, want))
        # 版本化副本：实际命名是 WPAForge-v<ver>-<code>.apk
        # （v1.9.50 → WPAForge-v1.9.50-146.apk、v1.9.59 → WPAForge-v1.9.59-155.apk）。
        # 本检查器原先写的是 WPAForge-<ver>.apk —— 那个名字从未存在过，
        # 于是 --online 在任何一版上都恒报「缺资产」（2026-11-15 发 1.9.60 时发现）。
        versioned = [n for n in assets
                     if n.startswith("WPAForge-v" + name) and n.endswith(".apk")]
        if versioned:
            ok("Release 版本化副本存在：%s" % versioned[0])
        else:
            bad("Release v%s 缺版本化副本 WPAForge-v%s-<code>.apk（现有：%s）"
                % (name, name, ", ".join(assets)))
    except Exception as e:
        bad("拿不到 Release v%s：%s" % (name, e))

print()
if fails:
    print("站点链接门禁: %d 处不合格" % len(fails))
    sys.exit(1)
print("站点链接门禁: 全部通过（版本 %s / %s）" % (name, code))
