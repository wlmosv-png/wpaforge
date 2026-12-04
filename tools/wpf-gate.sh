#!/bin/sh
# WPAForge 门禁：Java 侧全量编译 + 跑全部测试类 + 站点链接检查
#
# 用法: sh wpf-gate.sh [项目根] [--strict-root]
#   项目根省略时取环境变量 WPAFORGE_ROOT；再省则用 /workspace/promo-wpaforge。
#   --strict-root 打开后，测试里若仍出现硬编码的旧工作副本路径即判红。
#
# 2026-10-31（A 阶段）：被测根目录现在会**显式注入**给每个测试 JVM
#   （-Dwpaforge.root=...），测试类通过 TestPaths 解析，不再各自写死。
#   脚本在被测根上打指纹，并打印「实际被测的是哪一份源码」供核对。

set -u

P=""
while [ $# -gt 0 ]; do
  case "$1" in
    --strict-root) STRICT_ROOT=1; shift ;;
    *) P="$1"; shift ;;
  esac
done
[ -z "${P:-}" ] && P="${WPAFORGE_ROOT:-/workspace/promo-wpaforge}"
STRICT_ROOT="${STRICT_ROOT:-0}"

# ---------------------------------------------------------------- android.jar 解析
#
# 2026-12-05 修复：旧实现把默认值写死成某个开发者机器的路径
#   /storage/emulated/0/Download/TGAutoSign-build/tools/libs/android.jar
# 该路径在本机不存在，于是「不设 AJ 直接跑门禁」会 javac 全红 ——
# 而且报的是几千条 "package android.app does not exist"，
# 看起来像源代码编译失败，实际是环境缺 jar。这是最坑的一类假红。
#
# 现在按优先级解析，找不到就**明确报错退出**，不伪装成编译失败：
#   1. 环境变量 AJ（显式覆盖，最高优先）
#   2. 环境变量 ANDROID_HOME / ANDROID_SDK_ROOT + platforms/android-<N>
#   3. 项目内常见位置（<root>/android-sdk、/workspace/android-sdk）
#   4. 系统常见位置（$HOME/Android/Sdk、/opt/android-sdk）
# 支持路径含空格（全程加引号）。
resolve_android_jar() {
    # 1. 显式覆盖
    if [ -n "${AJ:-}" ]; then
        if [ -f "$AJ" ]; then
            echo "$AJ"
            return 0
        fi
        echo "!! AJ 指向的文件不存在：$AJ" >&2
        return 1
    fi

    _pick_from_sdk() {
        _sdk="$1"
        [ -n "$_sdk" ] || return 1
        [ -d "$_sdk/platforms" ] || return 1
        # 优先高版本；android-36 > android-35 > ...
        for _p in "$_sdk"/platforms/android-*; do
            [ -d "$_p" ] || continue
            if [ -f "$_p/android.jar" ]; then
                _best="$_p/android.jar"
            fi
        done
        [ -n "${_best:-}" ] && echo "$_best" && return 0
        return 1
    }

    # 2. 标准 SDK 环境变量
    for _v in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
        if _r=$(_pick_from_sdk "$_v"); then echo "$_r"; return 0; fi
    done

    # 3. 项目内 / 工作区常见位置
    for _c in "$P/android-sdk" "/workspace/android-sdk" "/workspace/eta/android-sdk"; do
        if _r=$(_pick_from_sdk "$_c"); then echo "$_r"; return 0; fi
    done

    # 4. 系统常见位置
    for _c in "${HOME:-/root}/Android/Sdk" "/opt/android-sdk" "/usr/lib/android-sdk"; do
        if _r=$(_pick_from_sdk "$_c"); then echo "$_r"; return 0; fi
    done

    return 1
}

AJ_RESOLVED=$(resolve_android_jar)
if [ -z "$AJ_RESOLVED" ]; then
    cat >&2 <<'AJERR'
!! 找不到 android.jar，门禁无法编译。

   这不是源代码编译错误，是环境缺 Android SDK 平台包。

   请任选一种方式解决：
     1) 显式指定：        AJ=/path/to/android.jar sh wpf-gate.sh <项目根>
     2) 设置 SDK 根：     export ANDROID_HOME=/path/to/android-sdk
     3) 放到默认位置：    <项目根>/android-sdk/platforms/android-35/android.jar

   已尝试的位置：
     - 环境变量 AJ
     - $ANDROID_HOME / $ANDROID_SDK_ROOT 下的 platforms/android-*
     - <项目根>/android-sdk、/workspace/android-sdk、/workspace/eta/android-sdk
     - $HOME/Android/Sdk、/opt/android-sdk、/usr/lib/android-sdk
AJERR
    exit 3
fi
AJ="$AJ_RESOLVED"
echo "android.jar : $AJ"

LIB=""
# Shizuku API jar（本地，app/libs 下）—— 让门禁能编译 ShizukuChannel
SHZ_JAR="$P/app/libs/shizuku-api.jar"
[ -f "$SHZ_JAR" ] && LIB="$SHZ_JAR"
OUT=/workspace/wpf-test/classes
SRCLIST=/workspace/wpf-src.txt
JLOG=/workspace/wpf-javac.log

# ---------------------------------------------------------------- 身份自证
if [ ! -d "$P/app/src/main/java" ]; then
  echo "!! 项目根不存在或结构不对: $P"
  exit 2
fi
P=$(cd "$P" && pwd)          # 规范化成绝对路径
echo "===== 被测项目根 ====="
echo "root      : $P"
echo "TestPaths : -Dwpaforge.root 传入同一值"
echo "包目录    : $P/app/src/main/java/io/github/wlmosv_png/wpaforge"
echo "指纹      :"
for f in app/src/main/java/io/github/wlmosv_png/wpaforge/audit/CrackEngine.java \
         app/src/main/java/io/github/wlmosv_png/wpaforge/SuccessRule.java \
         app/src/main/java/io/github/wlmosv_png/wpaforge/TestPaths.java; do
  if [ -f "$P/$f" ]; then
    printf '  %-64s %s\n' "$(basename "$f")" "$(md5sum "$P/$f" | cut -d' ' -f1)"
  else
    printf '  %-64s %s\n' "$(basename "$f")" "MISSING"
  fi
done

# ---------------------------------------------------------------- 残留检查
HARD_CWD=$(grep -rl "promo-wpaforge" "$P/app/src/main/java" 2>/dev/null | grep -v '/TestPaths\.java$' | grep -v '/R3AuditProbe\.java$')
if [ -n "$HARD_CWD" ]; then
  echo
  echo "!! 检测到仍写死旧工作副本路径的源码："
  printf '%s\n' "$HARD_CWD" | sed "s|^$P/|  |"
  if [ "$STRICT_ROOT" = "1" ]; then
    echo "   --strict-root 已开启 —— 判红"
    exit 3
  fi
  echo "   （未开 --strict-root，仅警告）"
fi

rm -rf "$OUT"; mkdir -p "$OUT"

find "$P/app/src/main/java" -name '*.java' > "$SRCLIST"
find "$P/build/out/gen" -name '*.java' >> "$SRCLIST"
echo
echo "源码文件数: $(wc -l < "$SRCLIST")"

echo "===== javac ====="
javac --release 17 -encoding UTF-8 -nowarn -cp "$AJ${LIB:+:$LIB}" -d "$OUT" @"$SRCLIST" > "$JLOG" 2>&1
JRC=$?
if [ $JRC -ne 0 ]; then
  echo "javac 失败（exit=$JRC）—— 判红，不给假绿"
  grep -E "error|错误" "$JLOG" | head -30
  exit 1
fi
echo "javac 通过（warning $(grep -ci warning "$JLOG") 条）"
echo "class 数: $(find "$OUT" -name '*.class' | wc -l)"

echo
echo "===== 运行测试（-D${WPAFORGE_ROOT_PROP:-wpaforge.root}=$P）====="
total_pass=0; total_fail=0; failed_classes=""; ran=0
for cf in $(find "$OUT" -name '*Test.class' | sort); do
  c=$(printf '%s' "$cf" | sed "s|^$OUT/||; s|/|.|g; s|.class$||")
  out=$(java -Dwpaforge.root="$P" -cp "/workspace/wpf-test/stub:$OUT:$AJ" "$c" 2>&1)
  # 两种输出格式都要认：「N 通过 / N 失败」与「pass=N fail=N」。
  p=$(printf '%s\n' "$out" | grep -oE '[0-9]+ 通过|pass=[0-9]+' | grep -oE '[0-9]+' | tail -1)
  f=$(printf '%s\n' "$out" | grep -oE '[0-9]+ 失败|fail=[0-9]+' | grep -oE '[0-9]+' | tail -1)
  [ -z "$p" ] && p=0
  [ -z "$f" ] && f=0
  ran=$((ran + 1))
  if [ "$p" = "0" ] && [ "$f" = "0" ]; then
    echo "  !! $c 没有解析到结果，判红"
    failed_classes="$failed_classes $c"
  fi
  total_pass=$((total_pass + p)); total_fail=$((total_fail + f))
  printf '%-46s %4s 通过 %3s 失败\n' "$c" "$p" "$f"
  if [ "$f" != "0" ]; then
    # 失败细节必须打出来 —— 只报「N 失败」而不说败在哪条，会让人误以为
    # 是环境噪声；2026-11-08 审计里就是靠这条才发现红在哪两个类上。
    printf '%s\n' "$out" | grep -E "^  FAIL|未预期异常|Exception" | sed 's/^/      /' | head -12
  fi
  [ "$f" != "0" ] && failed_classes="$failed_classes $c"
done

echo
echo "===== 站点链接门禁（页面/README 的版本与下载地址必须指向最新）====="
if [ -f "$P/tools/check-site-links.py" ]; then
  python3 "$P/tools/check-site-links.py" || failed_classes="$failed_classes site-links"
else
  echo "  !! 找不到 $P/tools/check-site-links.py —— 判红"
  failed_classes="$failed_classes site-links-missing"
fi

echo
echo "===== 汇总: $total_pass 通过 / $total_fail 失败 / 测试类 $ran 个 ====="
echo "===== 被测根: $P ====="
if [ -n "$failed_classes" ]; then echo "失败项:$failed_classes"; exit 1; fi
