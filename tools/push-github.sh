#!/usr/bin/env bash
# 把本地仓库推到 GitHub，并（可选）发一个 Release 供应用内更新检查读取。
#
# 用法：
#   GH_TOKEN=github_pat_xxx bash tools/push-github.sh              # 仓库名默认 eta-ime
#   GH_TOKEN=github_pat_xxx bash tools/push-github.sh eta输入法      # 自定仓库名
#   GH_TOKEN=github_pat_xxx bash tools/push-github.sh eta-ime 1.0.0  # 顺带发 v1.0.0 Release 并传 APK
#
# Token 只需要 repo 权限（classic: repo；fine-grained: Contents + Administration: read/write）。
# 中文仓库名可以建，但仓库 URL 会被百分号编码，应用内更新检查（api.github.com/repos/<owner>/<repo>）
# 对非 ASCII 路径兼容性不稳，所以默认用 eta-ime 作为 slug，展示名仍写「Eta 输入法」。
set -euo pipefail

# token 优先取环境变量；没有就读本机私有文件（600，不在仓库里），免得每次手输
TOKEN="${GH_TOKEN:-}"
if [ -z "$TOKEN" ] && [ -f "$HOME/.config/eta-ime/gh_token" ]; then
    TOKEN="$(tr -d '\r\n' < "$HOME/.config/eta-ime/gh_token")"
fi
NAME="${1:-eta-ime}"
RELEASE_TAG="${2:-}"
if [ -z "$TOKEN" ]; then
    echo "缺少 token：GH_TOKEN=xxx bash tools/push-github.sh [仓库名] [Release tag]" >&2
    exit 1
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
API="https://api.github.com"
AUTH=(-H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28")

echo "==> 1/4 校验身份"
LOGIN="$(curl -sS "${AUTH[@]}" "$API/user" | sed -n 's/.*"login": *"\([^"]*\)".*/\1/p' | head -1)"
[ -n "$LOGIN" ] || { echo "token 无效或没有 user 权限" >&2; exit 1; }
echo "    $LOGIN"

echo "==> 2/4 创建仓库 $LOGIN/$NAME"
curl -sS "${AUTH[@]}" -X POST "$API/user/repos" \
    -d "{\"name\":\"$NAME\",\"description\":\"Eta 输入法 · 能连接 Eta 的 Android 输入法（Kotlin）\",\"private\":false,\"has_issues\":true,\"has_wiki\":false}" \
    -o /tmp/gh_create.json
grep -q '"full_name"' /tmp/gh_create.json || cat /tmp/gh_create.json

echo "==> 3/4 推送 main"
git branch -M main
git remote remove origin 2>/dev/null || true
# 远端只写不带 token 的地址，避免凭据被固化进 .git/config
git remote add origin "https://github.com/$LOGIN/$NAME.git"
git push "https://x-access-token:$TOKEN@github.com/$LOGIN/$NAME.git" main:main

echo "==> 4/4 Release"
if [ -n "$RELEASE_TAG" ]; then
    # 取最新构建的 APK：目录里可能还留着旧版本，按修改时间倒序拿第一个
    APK="$(ls -1t build/EtaIME-*-release.apk 2>/dev/null | head -1 || true)"
    [ -n "$APK" ] || { echo "没找到 build/EtaIME-*-release.apk，先跑 ./build-local.sh release" >&2; exit 1; }
    # 发版说明：docs/release-notes-<tag>.md 存在就整篇带上，否则用一句兜底文案
    NOTES_FILE="docs/release-notes-$RELEASE_TAG.md"
    if [ -f "$NOTES_FILE" ]; then
        BODY_JSON="$(python3 -c 'import json,sys;print(json.dumps(open(sys.argv[1],encoding="utf-8").read(),ensure_ascii=False))' "$NOTES_FILE")"
    else
        BODY_JSON="\"Eta 输入法 $RELEASE_TAG\""
    fi
    curl -sS "${AUTH[@]}" -X POST "$API/repos/$LOGIN/$NAME/releases" \
        -d "{\"tag_name\":\"$RELEASE_TAG\",\"name\":\"Eta 输入法 $RELEASE_TAG\",\"body\":$BODY_JSON}" \
        -o /tmp/gh_rel.json
    UP="$(sed -n 's#.*"upload_url": *"\([^"{]*\).*#\1#p' /tmp/gh_rel.json | head -1)"
    [ -n "$UP" ] || { cat /tmp/gh_rel.json; exit 1; }
    curl -sS "${AUTH[@]}" -H "Content-Type: application/vnd.android.package-archive" \
        -X POST "$UP?name=$(basename "$APK")" --data-binary @"$APK" -o /tmp/gh_asset.json
    echo "    已上传 $(basename "$APK")"
else
    echo "    跳过（未指定 tag，例如：bash tools/push-github.sh eta-ime 1.0.0）"
fi

echo
echo "完成：https://github.com/$LOGIN/$NAME"
echo "应用内更新检查用的是代码常量 REPO；若不是 $LOGIN/$NAME，"
echo "在 /sdcard/Android/data/com.eta.ime/files/config.json 里加一行："
echo '  "update_repo": "'"$LOGIN/$NAME"'"'
echo "或者改 app/src/main/java/com/eta/ime/update/Updater.kt 的 REPO 后重新编译。"