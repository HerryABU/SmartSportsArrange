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
# WAL 模式下主库 md5 会因自动 checkpoint 变化，改用业务数据指纹校验真实库零污染
db_fingerprint() {
  python3 -c '
import json,sqlite3,sys
c=sqlite3.connect("file:"+sys.argv[1]+"?mode=ro",uri=True)
tables=["sports_meet","class_info","athlete","event","venue","registration","result","arrangement","event_schedule","sys_user"]
fp={t:c.execute("SELECT COUNT(*) FROM "+t).fetchone()[0] for t in tables}
row=c.execute("SELECT password FROM sys_user WHERE username=?",("admin",)).fetchone()
fp["admin_hash"]=row[0] if row else ""
c.close()
print(json.dumps(fp,sort_keys=True))
' "$1"
}
FP_BEFORE=$(db_fingerprint "$REAL_DB")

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

FP_AFTER=$(db_fingerprint "$REAL_DB")
if [ "$FP_BEFORE" != "$FP_AFTER" ]; then
  echo "FAIL: 真实库业务数据被改动 ($FP_BEFORE -> $FP_AFTER)"; RC=1
else
  echo "  PASS 真实库业务指纹未变化 ($FP_BEFORE)"
fi
echo "== 全链条检查结束 RC=$RC，隔离目录 $RUN =="
exit $RC
