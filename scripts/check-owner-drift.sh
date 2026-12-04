#!/bin/bash
RC='/c/Program Files/Redis/redis-cli.exe'
MYSQL='/d/MySQL/MySQL Server 8.0/bin/mysql.exe'
OUT=/tmp/owners_check
mkdir -p "$OUT"
"$RC" -n 3 KEYS 'ticket:*:owner' | tr -d '\r' | sed 's/^ticket://; s/:owner$//' | sort -n > "$OUT/redis.txt"
"$MYSQL" -N -B -u flowgo -pflowgo123456 approval_center_load3 -e 'SELECT id FROM ticket WHERE owner_id IS NOT NULL AND status=3' 2>/dev/null | tr -d '\r' | sort -n > "$OUT/db.txt"
echo -n 'redis_owner_keys='; wc -l < "$OUT/redis.txt"
echo -n 'db_processing_rows='; wc -l < "$OUT/db.txt"
echo -n 'in_redis_not_db='; comm -23 "$OUT/redis.txt" "$OUT/db.txt" | wc -l
echo -n 'in_db_not_redis='; comm -13 "$OUT/redis.txt" "$OUT/db.txt" | wc -l
echo 'stale_redis_sample:'; comm -23 "$OUT/redis.txt" "$OUT/db.txt" | head -5