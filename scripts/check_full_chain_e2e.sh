#!/usr/bin/env bash
# 全链条端到端检查：隔离运行目录 + DB 副本，真实库零改动。
# 覆盖：认证链 → 届隔离 → 基础数据 → 报名审核 → 赛程/直接编排 → 成绩排名 → 导出/Excel → 顺延复制 → 迁移信息 → 真 Chrome 遍历
set -u
ROOT="/c/Users/QBZ95/Desktop/tools/codes/sports"
ROOT_W="C:/Users/QBZ95/Desktop/tools/codes/sports"
JAR="${FULL_CHAIN_JAR:-$ROOT_W/sports-backend/target/sports-3.1.3.jar}"
REAL_DB="$ROOT/sports-backend/sports_meet.db"
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Eclipse Adoptium/jdk-21.0.10.7-hotspot}"
TMP="${TMPDIR:-/c/Users/QBZ95/AppData/Local/Temp}"
RUN="$TMP/full_chain_e2e_$$"
PORT="${FULL_CHAIN_PORT:-18992}"
HASH='$2a$10$tlN0NOmP3lnE2eUiBF/FH.SoapHvER6z1rpabuE0BHmWxu87C2.3C'
RC=0
PID=""

cleanup() {
  if [ -n "$PID" ]; then kill "$PID" 2>/dev/null || true; wait "$PID" 2>/dev/null || true; fi
}
trap cleanup EXIT

if [ ! -f "$JAR" ]; then echo "FAIL: jar 不存在 $JAR"; exit 9; fi
if [ ! -f "$REAL_DB" ]; then echo "FAIL: 真实库不存在 $REAL_DB"; exit 9; fi
MD5_BEFORE=$(md5sum "$REAL_DB" | awk '{print $1}')

echo "== 全链条端到端检查 (端口 $PORT) =="
mkdir -p "$RUN/data/logs"
cp -p "$REAL_DB" "$RUN/sports_meet.db"
cp -p "$REAL_DB-wal" "$RUN/sports_meet.db-wal" 2>/dev/null || true
cp -p "$REAL_DB-shm" "$RUN/sports_meet.db-shm" 2>/dev/null || true
for f in app-config.json installed.flag setup-config.json; do
  cp -p "$ROOT/sports-backend/data/$f" "$RUN/data/" 2>/dev/null || true
done
cd "$RUN" || exit 9

SMOKE_HASH="$HASH" python3 - <<'PY'
import os, sqlite3
c=sqlite3.connect('sports_meet.db')
c.execute("UPDATE sys_user SET password=? WHERE username='admin'", (os.environ['SMOKE_HASH'],))
c.commit(); c.close()
print('  seed: admin 密码固定为 Smoke@2026')
PY

"$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -jar "$JAR" --app.port=$PORT --app.host=127.0.0.1 > smoke_stdout.log 2>&1 &
PID=$!
READY=0
for i in $(seq 1 90); do
  CODE=$(curl -s --noproxy '*' -o /dev/null -w "%{http_code}" "http://127.0.0.1:$PORT/api/system/health" 2>/dev/null)
  if [ "$CODE" = "200" ]; then READY=1; echo "  端口就绪 (${i}s)"; break; fi
  sleep 2
done
if [ "$READY" != "1" ]; then echo "FAIL: jar 未就绪"; tail -40 smoke_stdout.log; exit 9; fi
sleep 5

python3 "$ROOT/scripts/check_full_chain_http.py" "http://127.0.0.1:$PORT" "$RUN/sports_meet.db" || RC=1
node "$ROOT/scripts/check_full_chain_browser.cjs" "http://127.0.0.1:$PORT" || RC=1

MD5_AFTER=$(md5sum "$REAL_DB" | awk '{print $1}')
if [ "$MD5_BEFORE" != "$MD5_AFTER" ]; then
  echo "FAIL: 真实库被改动 ($MD5_BEFORE -> $MD5_AFTER)"; RC=1
else
  echo "  PASS 真实库 md5 未变化 ($MD5_BEFORE)"
fi
echo "== 全链条检查结束 RC=$RC，隔离目录 $RUN =="
exit $RC
