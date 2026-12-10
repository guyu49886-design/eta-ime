#!/usr/bin/env bash
# EtaIME 本地构建脚本（不需要 Gradle / Android Studio）
#
# 依赖的 arm64 工具链（本机已就绪）：
#   /usr/lib/android-sdk/build-tools/debian/{aapt2,zipalign,apksigner}
#   /workspace/.sdk/platform34/android-34/android.jar     (compileSdk 34)
#   /workspace/.sdk/r8.jar                                (d8 8.7.18)
#   /workspace/.sdk/kotlinc/bin/kotlinc                   (Kotlin 2.1.0)
#   JDK 21（kotlinc 2.1 在 JDK25 上会因版本号 "25.0.5.1" 解析崩，必须切 21）
#
# 用法：
#   ./build-local.sh              # release（签名）
#   ./build-local.sh debug        # 不签名，快速编译
# 产物：build/EtaIME-<ver>-<type>.apk
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${SDK_ROOT:-/workspace/.sdk}"
BT="${BUILD_TOOLS:-/usr/lib/android-sdk/build-tools/debian}"
ANDROID_JAR="$SDK/platform34/android-34/android.jar"
R8_JAR="$SDK/r8.jar"
KOTLINC="$SDK/kotlinc/bin/kotlinc"
JAVA21="${JAVA21_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}"

APPID="com.eta.ime"
VERSION_CODE="3"
VERSION_NAME="1.2.0"

MODE="${1:-release}"
BUILD="$ROOT/build"
KS="$ROOT/keystore/eta-ime.jks"
KSPASS_FILE="$ROOT/keystore/password.txt"
KS_ALIAS="etaimelab"

rm -rf "$BUILD"
mkdir -p "$BUILD"/{gen,classes,dex,apk}

echo "==> 1/7 资源编译 (aapt2 compile)"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$BUILD/res.zip"

echo "==> 2/7 清单预处理（注入 package / applicationId 占位符）"
sed -e "s#\${applicationId}#$APPID#g" \
    -e "s#<manifest #<manifest package=\"$APPID\" #" \
    "$ROOT/app/src/main/AndroidManifest.xml" > "$BUILD/AndroidManifest.xml"

echo "==> 3/7 资源链接 (aapt2 link)"
"$BT/aapt2" link \
    -o "$BUILD/apk/base.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$BUILD/AndroidManifest.xml" \
    -R "$BUILD/res.zip" \
    -A "$ROOT/app/src/main/assets" \
    --java "$BUILD/gen" \
    --min-sdk-version 34 \
    --target-sdk-version 36 \
    --version-code "$VERSION_CODE" \
    --version-name "$VERSION_NAME" \
    --auto-add-overlay

echo "==> 4/7 R.java"
javac -nowarn --release 11 -cp "$ANDROID_JAR" -d "$BUILD/classes" \
    $(find "$BUILD/gen" -name '*.java')

echo "==> 5/7 Kotlin 编译"
JAVA_HOME="$JAVA21" "$KOTLINC" \
    -nowarn -jvm-target 11 -no-reflect \
    -classpath "$ANDROID_JAR:$BUILD/classes" \
    -d "$BUILD/classes" \
    $(find "$ROOT/app/src/main/java" -name '*.kt')

echo "==> 6/7 dex (d8)"
# Kotlin 标准库必须作为 program input 一起 dex，否则运行时 ClassNotFoundException: kotlin.jvm.internal.Intrinsics
java -cp "$R8_JAR" com.android.tools.r8.D8 \
    --release --min-api 34 --lib "$ANDROID_JAR" \
    --output "$BUILD/dex" \
    $(find "$BUILD/classes" -name '*.class') \
    "$SDK/kotlinc/lib/kotlin-stdlib.jar"

cp "$BUILD/apk/base.apk" "$BUILD/apk/unsigned.apk"
( cd "$BUILD/dex" && zip -q -X "$BUILD/apk/unsigned.apk" classes*.dex )

echo "==> 7/7 对齐 + 签名"
"$BT/zipalign" -f -p 4 "$BUILD/apk/unsigned.apk" "$BUILD/apk/aligned.apk"

if [ "$MODE" = "debug" ]; then
    OUT="$BUILD/EtaIME-$VERSION_NAME-debug-unsigned.apk"
    cp "$BUILD/apk/aligned.apk" "$OUT"
else
    if [ ! -f "$KS" ]; then
        echo "缺少签名密钥 $KS —— 先跑 tools/make_keystore.sh" >&2
        exit 1
    fi
    PW="$(tr -d '\r\n' < "$KSPASS_FILE")"
    OUT="$BUILD/EtaIME-$VERSION_NAME-release.apk"
    "$BT/apksigner" sign \
        --ks "$KS" --ks-key-alias "$KS_ALIAS" \
        --ks-pass "pass:$PW" \
        --key-pass "pass:$PW" \
        --min-sdk-version 34 \
        --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
        --out "$OUT" "$BUILD/apk/aligned.apk"
    "$BT/apksigner" verify --print-certs "$OUT" | head -6
fi

ls -la "$OUT"
echo "OK $OUT"