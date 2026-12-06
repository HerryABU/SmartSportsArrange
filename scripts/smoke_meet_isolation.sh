#!/usr/bin/env bash
# 3.0 届隔离真实 jar 冒烟：schema 迁移 / 新届空视图 / 顺延复制 / 切回旧届
#
# 在隔离目录用真实库副本启动 jar（真库零改动），验证：
#   A 迁移：athlete/class_info/arrangement 等表补出 meet_id，存量行回填到最早届
#   B 唯一：复合唯一改成含 meet_id（同号可跨届各存一份）
#   C 新届空：新建非顺延届并设为当前届 → 运动员/班级/报名列表为空，项目表仍在
#   D 顺延复制：新建勾选顺延的届 → 运动员/班级/报名复制过来且 id 已重映射
#   E 切回旧届：切回第1届后数据仍在（不物理删除）
set -u
ROOT="/c/Users/QBZ95/Desktop/tools/codes/sports"
ROOT_W="C:/Users/QBZ95/Desktop/tools/codes/sports"
JAR="${SMOKE_JAR:-$ROOT_W/sports-backend/target/sports-3.0.3.jar}"
REAL_DB="/c/Users/QBZ95/Desktop/tools/tests/sports/sports_meet.db"
MD5_BEFORE=$(md5sum "$REAL_DB" | awk '{print $1}')
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Java/jdk-21.0.10}"
TMP="${TMPDIR:-/c/Users/QBZ95/AppData/Local/Temp}"
RUN="$TMP/smoke_isolation_$$"
PORT="${SMOKE_PORT:-18915}"
RC=0
HASH='$2a$10$tlN0NOmP3lnE2eUiBF/FH.SoapHvER6z1rpabuE0BHmWxu87C2.3C'

pass(){ echo "  PASS $1"; }
fail(){ echo "  FAIL $1"; RC=1; }

if [ ! -f "$JAR" ]; then echo "FAIL: jar 不存在 $JAR"; exit 9; fi
rm -rf "$RUN" 2>/dev/null; mkdir -p "$RUN/data/logs"
cp -p "$REAL_DB" "$RUN/sports_meet.db"
# 源库升级后启用 WAL：未 checkpoint 的事务在 -wal 里，只复制主库会丢数据（副本不一致）
cp -p "$REAL_DB-wal" "$RUN/sports_meet.db-wal" 2>/dev/null || true
for f in app-config.json installed.flag setup-config.json; do
  cp -p "$ROOT/sports-backend/data/$f" "$RUN/data/" 2>/dev/null || true
done
cd "$RUN" || exit 9
SMOKE_HASH="$HASH" python3 - <<'PY'
import os, sqlite3
c=sqlite3.connect("sports_meet.db")
c.execute("UPDATE sys_user SET password=? WHERE username='admin'",(os.environ["SMOKE_HASH"],))
c.commit(); c.close()
PY

java -jar "$JAR" --app.port=$PORT > smoke_stdout.log 2>&1 &
PID=$!
READY=0
for i in $(seq 1 90); do
  CODE=$(curl -s --noproxy '*' -o /dev/null -w "%{http_code}" "http://127.0.0.1:$PORT/api/system/health" 2>/dev/null)
  if [ "$CODE" = "200" ]; then echo "==> 端口就绪 ${i}s"; READY=1; break; fi
  sleep 2
done
if [ "$READY" != "1" ]; then echo "FAIL: jar 未就绪"; tail -40 smoke_stdout.log; kill $PID 2>/dev/null; exit 9; fi
sleep 5

TOKEN=""
for attempt in 1 2 3; do
  LOGIN=$(curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/auth/login" \
    -H 'Content-Type: application/json' -d '{"username":"admin","password":"Smoke@2026"}')
  TOKEN=$(printf '%s' "$LOGIN" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('accessToken',''))" 2>/dev/null)
  [ -n "$TOKEN" ] && break
  sleep 3
done
[ -z "$TOKEN" ] && { echo "FAIL: 登录失败"; kill $PID 2>/dev/null; exit 9; }
AUTH="Authorization: Bearer $TOKEN"
api(){ curl -s --noproxy '*' -H "$AUTH" "http://127.0.0.1:$PORT$1"; }

echo "===== A 迁移：meet_id 列 + 回填 ====="
python3 - <<'PY'
import sqlite3
c=sqlite3.connect("sports_meet.db")
ok=True
for t in ['athlete','class_info','arrangement','event_schedule','referee','event_referee','arrangement_reservation','order_book_entry','admin_time_protection','notification']:
    cols=[r[1] for r in c.execute('pragma table_info(%s)'%t)]
    if 'meet_id' not in cols: print('  FAIL 缺列',t); ok=False
print('  PASS A1 十张业务表均有 meet_id' if ok else '  FAIL A1')
for t in ['athlete','class_info','arrangement','event_schedule']:
    bad=c.execute('select count(*) from %s where meet_id is null'%t).fetchone()[0]
    if bad>0: print('  FAIL 未回填',t,bad); ok=False
print('  PASS A2 存量行已回填最早届' if ok else '  FAIL A2')
idx=[r[0] for r in c.execute("select name from sqlite_master where type='index' and name like 'ux_%_meet%'")]
need=['ux_athlete_meet_number','ux_athlete_meet_student_id','ux_class_meet_name','ux_registration_athlete_event_meet']
for n in need:
    if n not in idx: print('  FAIL 缺复合唯一',n); ok=False
print('  PASS A3 复合唯一索引已含 meet_id' if ok else '  FAIL A3')
c.close()
PY

echo "===== C 新建非顺延届 → 当前届空视图 ====="
# 先确保第1届为当前届，拿到基线
curl -s --noproxy '*' -X POST -H "$AUTH" "http://127.0.0.1:$PORT/api/meets/1/activate" >/dev/null
sleep 1
BASE_ATH=$(api "/api/athletes?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
echo "  旧届运动员总数=$BASE_ATH"
[ "${BASE_ATH:-0}" -gt 0 ] && pass "C0 旧届基线>0" || fail "C0 旧届基线为0（恒真风险）"
NEW=$(curl -s --noproxy '*' -X POST -H "$AUTH" -H 'Content-Type: application/json' \
  "http://127.0.0.1:$PORT/api/meets" \
  -d '{"edition":3,"season":"夏季","year":2028,"active":true,"copyFromActive":false}')
echo "  新建响应=${NEW:0:200}"
NEW_ID=$(printf '%s' "$NEW" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('id',''))" 2>/dev/null)
[ -n "$NEW_ID" ] && pass "C1 新建空届 id=$NEW_ID" || fail "C1 新建失败"
sleep 1
EMPTY_ATH=$(api "/api/athletes?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
EMPTY_CLS=$(api "/api/classes?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
EMPTY_REG=$(api "/api/registrations?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
EVENTS=$(api "/api/events" | python3 -c "import sys,json;d=json.load(sys.stdin).get('data',[]);print(len(d) if isinstance(d,list) else 0)" 2>/dev/null)
echo "  新届: 运动员=$EMPTY_ATH 班级=$EMPTY_CLS 报名=$EMPTY_REG 项目=$EVENTS"
[ "${EMPTY_ATH:-1}" = "0" ] && pass "C2 运动员为空" || fail "C2 运动员非空"
[ "${EMPTY_CLS:-1}" = "0" ] && pass "C3 班级为空" || fail "C3 班级非空"
[ "${EMPTY_REG:-1}" = "0" ] && pass "C4 报名为空" || fail "C4 报名非空"
[ "${EVENTS:-0}" -gt 0 ] && pass "C5 项目表保留" || fail "C5 项目表丢失"

echo "===== D 顺延复制 ====="
# 切回第1届作为源，新建顺延届并设当前届
curl -s --noproxy '*' -X POST -H "$AUTH" "http://127.0.0.1:$PORT/api/meets/1/activate" >/dev/null
sleep 1
CLONE=$(curl -s --noproxy '*' -X POST -H "$AUTH" -H 'Content-Type: application/json' \
  "http://127.0.0.1:$PORT/api/meets" \
  -d '{"edition":4,"season":"秋季","year":2029,"active":true,"copyFromActive":true}')
echo "  顺延响应=${CLONE:0:200}"
CLONE_ID=$(printf '%s' "$CLONE" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('id',''))" 2>/dev/null)
[ -n "$CLONE_ID" ] && pass "D1 顺延届创建 id=$CLONE_ID" || fail "D1 顺延创建失败"
sleep 2
C_ATH=$(api "/api/athletes?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
C_REG=$(api "/api/registrations?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
echo "  顺延届: 运动员=$C_ATH 报名=$C_REG（基线 $BASE_ATH）"
[ "${C_ATH:-0}" -gt 0 ] && pass "D2 运动员已复制" || fail "D2 运动员未复制"
[ "${C_REG:-0}" -gt 0 ] && pass "D3 报名已复制" || fail "D3 报名未复制"
python3 - "$CLONE_ID" <<'PY'
import sys,sqlite3
mid=int(sys.argv[1]); c=sqlite3.connect("sports_meet.db")
# 外键重映射校验：本届报名的 athlete_id 必须都属于本届运动员
bad=c.execute("""select count(*) from registration r where r.meet_id=? and r.athlete_id not in
  (select id from athlete where meet_id=?)""",(mid,mid)).fetchone()[0]
print('  PASS D4 报名外键已重映射到本届运动员' if bad==0 else '  FAIL D4 外键仍指向旧届: %d'%bad)
c.close()
PY

echo "===== E 切回旧届数据仍在 ====="
curl -s --noproxy '*' -X POST -H "$AUTH" "http://127.0.0.1:$PORT/api/meets/1/activate" >/dev/null
sleep 1
BACK=$(api "/api/athletes?page=1&size=1" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('total',0))" 2>/dev/null)
echo "  切回第1届运动员=$BACK"
[ "${BACK:-0}" -gt 0 ] && pass "E1 旧届数据未删除" || fail "E1 旧届数据丢失"

echo "===== F issue#1：本届软删班级后重建 ====="
# 在旧届(第1届)取一个班级 id，软删后用同名同编码重建，应复用原 id 且不再 500
CLS_ID=$(api "/api/classes?page=1&size=1" | python3 -c "import sys,json;r=json.load(sys.stdin).get('data',{}).get('records',[]);print(r[0]['id'] if r else '')" 2>/dev/null)
CLS_NAME=$(api "/api/classes?page=1&size=1" | python3 -c "import sys,json;r=json.load(sys.stdin).get('data',{}).get('records',[]);print(r[0]['name'] if r else '')" 2>/dev/null)
CLS_CODE=$(api "/api/classes?page=1&size=1" | python3 -c "import sys,json;r=json.load(sys.stdin).get('data',{}).get('records',[]);print(r[0].get('code','') if r else '')" 2>/dev/null)
if [ -n "$CLS_ID" ]; then
  curl -s --noproxy '*' -X DELETE -H "$AUTH" "http://127.0.0.1:$PORT/api/classes/$CLS_ID" >/dev/null
  sleep 1
  RECREATE=$(curl -s --noproxy '*' -X POST -H "$AUTH" -H 'Content-Type: application/json' \
    "http://127.0.0.1:$PORT/api/classes" -d "{\"name\":\"$CLS_NAME\",\"code\":\"$CLS_CODE\",\"grade\":\"高一\"}")
  RCODE=$(printf '%s' "$RECREATE" | python3 -c "import sys,json;print(json.load(sys.stdin).get('code',0))" 2>/dev/null)
  RID=$(printf '%s' "$RECREATE" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('id',''))" 2>/dev/null)
  echo "  重建响应 code=$RCODE id=$RID（原 $CLS_ID）"
  [ "$RCODE" = "200" ] && [ "$RID" = "$CLS_ID" ] && pass "F1 软删班级重建成功且复用原 id" || fail "F1 重建失败: ${RECREATE:0:150}"
else
  fail "F0 取不到班级样本"
fi

echo "===== G issue#2：软删项目后重建同 code ====="
EVT_ID=$(api "/api/events" | python3 -c "import sys,json;r=json.load(sys.stdin).get('data',[]);print(r[0]['id'] if r else '')" 2>/dev/null)
EVT_CODE=$(api "/api/events" | python3 -c "import sys,json;r=json.load(sys.stdin).get('data',[]);print(r[0].get('code','') if r else '')" 2>/dev/null)
EVT_NAME=$(api "/api/events" | python3 -c "import sys,json;r=json.load(sys.stdin).get('data',[]);print(r[0].get('name','') if r else '')" 2>/dev/null)
if [ -n "$EVT_ID" ] && [ -n "$EVT_CODE" ]; then
  curl -s --noproxy '*' -X DELETE -H "$AUTH" "http://127.0.0.1:$PORT/api/events/$EVT_ID" >/dev/null
  sleep 1
  RECREATE=$(curl -s --noproxy '*' -X POST -H "$AUTH" -H 'Content-Type: application/json' \
    "http://127.0.0.1:$PORT/api/events" -d "{\"name\":\"$EVT_NAME\",\"code\":\"$EVT_CODE\"}")
  RCODE=$(printf '%s' "$RECREATE" | python3 -c "import sys,json;print(json.load(sys.stdin).get('code',0))" 2>/dev/null)
  RID=$(printf '%s' "$RECREATE" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('id',''))" 2>/dev/null)
  echo "  项目重建响应 code=$RCODE id=$RID（原 $EVT_ID）"
  [ "$RCODE" = "200" ] && [ "$RID" = "$EVT_ID" ] && pass "G1 软删项目重建成功且复用原 id" || fail "G1 重建失败: ${RECREATE:0:150}"
else
  fail "G0 取不到项目样本"
fi

echo "===== H SQLite WAL + busy_timeout + 并发写 ====="
python3 - <<'PY'
b=open("sports_meet.db","rb").read(32)
print('  DB header write_version=%d read_version=%d' % (b[18],b[19]))
PY
CPIDS=""
for i in $(seq 1 20); do
  curl -s --noproxy '*' -H "$AUTH" -H 'Content-Type: application/json' -X POST \
    "http://127.0.0.1:$PORT/api/events" -d "{\"name\":\"BUSY$i\",\"code\":\"BUSY$i\"}" > "$RUN/conc_$i.json" &
  CPIDS="$CPIDS $!"
done
for i in $(seq 1 20); do
  curl -s --noproxy '*' -H "$AUTH" "http://127.0.0.1:$PORT/api/events" > "$RUN/read_$i.json" &
  CPIDS="$CPIDS $!"
done
for p in $CPIDS; do wait $p; done
BAD=$(grep -l 'SQLITE_BUSY\|database is locked' "$RUN"/conc_*.json "$RUN"/read_*.json 2>/dev/null | wc -l)
OKCNT=$(python3 -c "
import glob,json
n=0
for p in glob.glob('conc_*.json'):
    try:
        if json.load(open(p)).get('code')==200: n+=1
    except Exception: pass
print(n)
")
READOK=$(python3 -c "
import glob,json
n=0
for p in glob.glob('read_*.json'):
    try:
        if json.load(open(p)).get('code')==200: n+=1
    except Exception: pass
print(n)
")
CONNTMO=$(grep -l 'Connection is not available\|request timed out' "$RUN"/conc_*.json "$RUN"/read_*.json 2>/dev/null | wc -l)
echo "  并发 20 写 + 20 读：读成功 $READOK/20，写成功 $OKCNT/20，BUSY $BAD，连接池超时 $CONNTMO"
# 3.0.3：pool=1 时一个慢请求占死唯一连接 → 全站 500；现在池=8，首要断言是读接口不受写影响、无连接池超时。
[ "$READOK" -ge 18 ] && pass "H1 并发读接口基本全成功" || fail "H1 读接口失败过多 $READOK/20"
[ "$CONNTMO" = "0" ] && pass "H2 无连接池超时" || fail "H2 出现连接池超时 $CONNTMO 次"
[ "$OKCNT" -ge 15 ] && pass "H3 并发写基本成功" || fail "H3 写成功数过低 $OKCNT/20"

kill $PID 2>/dev/null; wait $PID 2>/dev/null
MD5_AFTER=$(md5sum "$REAL_DB" | awk '{print $1}')
[ "$MD5_BEFORE" = "$MD5_AFTER" ] && pass "真库未改动" || fail "真库被改动！"
echo "===== EXIT_RC=$RC ====="
exit $RC
