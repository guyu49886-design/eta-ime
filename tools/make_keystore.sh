#!/usr/bin/env bash
# 生成本项目专属的私人签名密钥（只在本机保留，绝不入仓库）。
# 密钥丢失 = 老用户无法覆盖安装升级，务必自行离线备份 keystore/ 目录。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KS="$ROOT/keystore/eta-ime.jks"
PWF="$ROOT/keystore/password.txt"
ALIAS="etaimelab"

mkdir -p "$ROOT/keystore"
chmod 700 "$ROOT/keystore"
if [ -f "$KS" ]; then
    echo "已存在：$KS（不覆盖）"
    exit 0
fi
PW="$(head -c 18 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)"
printf '%s' "$PW" > "$PWF"
chmod 600 "$PWF"

keytool -genkeypair -v \
    -keystore "$KS" \
    -storetype PKCS12 \
    -alias "$ALIAS" \
    -keyalg RSA -keysize 4096 -validity 36500 \
    -dname "CN=EtaIME (personal build), OU=Personal, O=etaimelab, C=CN" \
    -storepass "$PW" -keypass "$PW"

echo
echo "生成完成：$KS"
echo "口令： keystore/password.txt（已 gitignore）"
"$ROOT/../../usr/lib/jvm/java-21-openjdk-arm64/bin/keytool" -list -v \
    -keystore "$KS" -storepass "$PW" 2>/dev/null | grep -E "Alias|Valid|SHA256" | head -6 || true