#!/usr/bin/env bash
# 在 JVM 上跑**真实的** PinyinEngine.kt：把 android.content / android.os / android.util
# 用最小桩替掉，Personal 换成内存版（见 src/com/eta/ime/data/Personal.kt）。
#
# 用法：bash tools/jvm-cand/run.sh [输出目录]
# 输出：词库加载耗时 / 16 个验收码的候选 / 双拼还原 / 码->词记忆置顶
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
SDK="${SDK_ROOT:-/workspace/.sdk}"
JAVA21="${JAVA21_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}"
OUT="${1:-/tmp/eta-cand-test}"
rm -rf "$OUT" && mkdir -p "$OUT"

JAVA_HOME="$JAVA21" "$SDK/kotlinc/bin/kotlinc" -nowarn -d "$OUT/classes" \
  "$HERE/src/android/content/Context.kt" \
  "$HERE/src/android/os/SystemClock.kt" \
  "$HERE/src/android/util/Log.kt" \
  "$HERE/src/com/eta/ime/data/Personal.kt" \
  "$ROOT/app/src/main/java/com/eta/ime/pinyin/PinyinEngine.kt" \
  "$ROOT/app/src/main/java/com/eta/ime/pinyin/Schemes.kt" \
  "$HERE/src/Main.kt"

"$JAVA21/bin/java" -Xmx512m -cp "$OUT/classes:$SDK/kotlinc/lib/kotlin-stdlib.jar" \
  MainKt "$ROOT/app/src/main/assets"
