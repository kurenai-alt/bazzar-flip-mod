#!/usr/bin/env bash
# core（Minecraft に依存しない計算部分）の単体テストを実行する。
# 使い方: tests/run-core-tests.sh [gson.jar のパス]   （既定: /root/lib/gson.jar か、~/.m2 等から探す）
set -euo pipefail
cd "$(dirname "$0")/.."
GSON="${1:-}"
if [ -z "$GSON" ]; then
  for c in /root/lib/gson.jar "$HOME/lib/gson.jar" $(find "$HOME/.gradle" -name 'gson-*.jar' 2>/dev/null | head -1); do
    [ -f "$c" ] && GSON="$c" && break
  done
fi
[ -f "$GSON" ] || { echo "gson.jar が見つかりません（引数で指定してください）"; exit 2; }
OUT=$(mktemp -d)
javac -encoding UTF-8 -cp "$GSON" -d "$OUT" \
  $(find src/main/java/com/bazaarflip/core -name '*.java') \
  $(find tests/core -name '*.java')
java -cp "$OUT:$GSON" com.bazaarflip.core.CoreTests
