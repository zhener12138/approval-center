#!/usr/bin/env bash
# 炸点实验 3：同一 X-Request-Id 并发重放，验证幂等闸是否真的挡住重复认领
# 用法: bash idempotent-dup.sh <port> <ticketId> <concurrency>
set -u
PORT=$1
TICKET=$2
N=${3:-40}
BASE="http://127.0.0.1:$PORT"
REQ="dup-probe-$PORT-$TICKET-$(date +%s)"

TOKEN=$(curl -s -m 10 -X POST "$BASE/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d '{"username":"agent1","password":"123456"}' \
  | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
if [ -z "$TOKEN" ]; then echo "login failed"; exit 1; fi

echo "port=$PORT ticket=$TICKET concurrency=$N requestId=$REQ"
TMP=$(mktemp -d)
for i in $(seq 1 "$N"); do
  curl -s -m 15 -X POST "$BASE/api/v1/tickets/$TICKET/grab" \
    -H "Authorization: Bearer $TOKEN" \
    -H "X-Request-Id: $REQ" \
    -o "$TMP/r$i.json" &
done
wait

# 逐条抽取业务码并计数（每个文件单独一行，否则 40 个无换行结尾的 JSON 会被拼成一行）
for f in "$TMP"/r*.json; do
  sed -n 's/.*"code":\([0-9]*\).*/\1/p' "$f"
  echo
done | grep -v '^$' | sort | uniq -c | sort -k2 -n
echo "--- 响应总条数 ---"
ls "$TMP" | wc -l
rm -rf "$TMP"