#!/usr/bin/env bash
# 确定性真实 jar 冒烟：径赛串行 / 多场地并行 / 径田可顺延与跨天不误报
#
# 数据全部为固定 fixture（固定 ID、名称、编号、时间），不使用随机数、不使用 datetime('now')：
#   场地   SMK-TA(冒烟跑道A) / SMK-TB(冒烟跑道B) / SMK-FA(冒烟田赛区)
#   项目   SMK-100/200/400/800（径赛）、SMK-LJ/SMK-SP（田赛）
#   运动员 SMK-A01..SMK-A32，径赛四项目互不相交；田赛与径赛共享前 16 人，用于验证径田语义
#   时间   注册时间固定 2026-09-01 08:00:00，比赛日固定 2026-09-20 / 2026-09-21
#
# 三个场景共用一个 jar 进程（隔离运行目录 + DB 副本，真实库零改动）：
#   A 单跑道：100/200/400/800 米严格串行（前一项结束后才开下一项）
#   B 双跑道：仅不同跑道之间才并行，每条跑道同刻仍只有 1 项；全局并发 <= 场地数
#   C 径田兼项 + 跨天：共享运动员的径赛/田赛不得产生「严重」兼项冲突
#
# 勿回退的踩坑点：
#   1) 只有 /api/schedule/auto（落库）消费 trackSlots；/api/schedule/plan 只读预演不能验证
#   2) autoSchedule 会 deleteAllSchedules -> 必须在隔离目录用 DB 副本跑
#   3) 原生 SQL seed 绕过 @Builder.Default -> 所有会被拆箱的字段必须显式赋值
#   4) status 用小写 approved；occupies_track=0（否则被判成田赛方法）
#   5) 断言走 JSON 数值与 SQLite 查询，不依赖中文日志文本
set -u
ROOT="/c/Users/QBZ95/Desktop/tools/codes/sports"
ROOT_W="C:/Users/QBZ95/Desktop/tools/codes/sports"
JAR="${SMOKE_JAR:-$ROOT_W/sports-backend/target/sports-2.9.2.jar}"
REAL_DB="$ROOT/sports-backend/sports_meet.db"
REAL_DB_MD5_BEFORE=$(md5sum "$REAL_DB" | awk '{print $1}')
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Eclipse Adoptium/jdk-21.0.10.7-hotspot}"
TMP="${TMPDIR:-/c/Users/QBZ95/AppData/Local/Temp}"
RUN="$TMP/smoke_det_$$"
PORT="${SMOKE_PORT:-18911}"
RC=0
# Smoke@2026 的固定 BCrypt 哈希（写死，避免每次冒烟生成随机盐）
HASH='$2a$10$tlN0NOmP3lnE2eUiBF/FH.SoapHvER6z1rpabuE0BHmWxu87C2.3C'

if [ ! -f "$JAR" ]; then echo "FAIL: jar 不存在: $JAR"; exit 9; fi

# 0) 隔离运行目录：DB 副本 + 最小配置
rm -rf "$RUN" 2>/dev/null
mkdir -p "$RUN/data/logs"
cp -p "$REAL_DB" "$RUN/sports_meet.db"
for f in app-config.json installed.flag setup-config.json; do
  cp -p "$ROOT/sports-backend/data/$f" "$RUN/data/" 2>/dev/null || true
done

# 1) 固定 fixture seed（只写副本）
cd "$RUN" || exit 9
SMOKE_HASH="$HASH" python3 - <<'PY'
import os, sqlite3
c = sqlite3.connect("sports_meet.db"); cur = c.cursor()
cur.execute("UPDATE sys_user SET password=? WHERE username='admin'", (os.environ["SMOKE_HASH"],))
cur.execute("DELETE FROM registration WHERE event_id BETWEEN 9301 AND 9306")
cur.execute("DELETE FROM event WHERE id BETWEEN 9301 AND 9306")
cur.execute("DELETE FROM athlete WHERE id BETWEEN 9401 AND 9480")
cur.execute("DELETE FROM venue WHERE code IN ('SMK-TA','SMK-TB','SMK-FA')")
FIXED = '2026-09-01 08:00:00'
cur.executemany(
    "INSERT INTO venue(id,code,name,type,parallel_max,capacity,enabled,sort_order,created_at,updated_at) "
    "VALUES(?,?,?,?,?,?,?,?,?,?)", [
    (9201, 'SMK-TA', '冒烟跑道A', 'track', 8, 8, 1, 1, FIXED, FIXED),
    (9202, 'SMK-TB', '冒烟跑道B', 'track', 8, 8, 1, 2, FIXED, FIXED),
    (9203, 'SMK-FA', '冒烟田赛区', 'field', 3, 8, 1, 3, FIXED, FIXED),
])
tracks = [(9301, '冒烟100米', 'SMK-100'), (9302, '冒烟200米', 'SMK-200'),
          (9303, '冒烟400米', 'SMK-400'), (9304, '冒烟800米', 'SMK-800')]
for i, (eid, name, code) in enumerate(tracks, 1):
    cur.execute("""INSERT INTO event(id,name,code,track,lane_count,gender_limit,grade_group,
        category,need_heats,occupies_track,is_enabled,sort_order,concurrency,max_participants,
        default_lanes,created_at,updated_at)
        VALUES(?,?,?,1,8,'M','高一','径赛',0,0,1,?,8,100,8,?,?)""",
        (eid, name, code, i, FIXED, FIXED))
# 32 名固定运动员：径赛四项目各用 8 人，彼此不相交，避免兼项避让掩盖并行能力
for k in range(4):
    for j in range(1, 9):
        aid = 9401 + k * 8 + j - 1
        cur.execute("INSERT INTO athlete(id,name,number,gender,grade,status,graduated,created_at,updated_at) "
                    "VALUES(?,?,?,?,?,?,0,?,?)",
                    (aid, f"SMK-A{aid-9400:02d}", f"SMK-A{aid-9400:02d}", 'M', '高一', 'active', FIXED, FIXED))
def enroll(eid, first_aid):
    for j in range(8):
        cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,created_at,updated_at,registration_time,
            team,team_no,source) VALUES(?,?,?,'approved',?,?,?,0,0,'manual')""",
            (9500 + eid * 10 + j, first_aid + j, eid, FIXED, FIXED, FIXED))
for k, (eid, _, _) in enumerate(tracks):
    enroll(eid, 9401 + k * 8)
# 原生 SQL 绕过 @Builder.Default -> 显式补齐所有会被拆箱的字段
cur.execute("""UPDATE event SET
      team=0, team_members=0, draw_lots=0, fun_sports=0, cooperative=0,
      advance_count=8, rank_order=0, max_per_heat=8, scoring_type='global',
      advance_percent=NULL, group_size=8, bundle_group=NULL, referees_per_group=0,
      per_batch_minutes=NULL, interval_minutes=5, max_duration_minutes=NULL,
      schedule_mode=NULL, distance_type=NULL, default_venue=NULL, default_venue_code=NULL
    WHERE id BETWEEN 9301 AND 9306""")
c.commit(); c.close()
print("fixture seed OK: venues=3 track_events=4 athletes=32 registrations=32")
PY
SEED_RC=$?
if [ "$SEED_RC" != "0" ]; then echo "FAIL: seed 失败"; exit 9; fi

# 2) 启动 jar（隔离 cwd -> ./sports_meet.db 指向副本）
"$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -jar "$JAR" --app.port=$PORT --app.host=127.0.0.1 > smoke_stdout.log 2>&1 &
PID=$!
echo "jar pid=$PID cwd=$RUN jar=$JAR"
READY=0
for i in $(seq 1 60); do
  CODE=$(curl -s --noproxy '*' -o /dev/null -w "%{http_code}" "http://127.0.0.1:$PORT/api/system/health" 2>/dev/null)
  if [ "$CODE" = "200" ]; then echo "==> 端口 $PORT 就绪 (${i}s)"; READY=1; break; fi
  sleep 2
done
if [ "$READY" != "1" ]; then echo "FAIL: jar 未在 120s 内就绪"; tail -25 smoke_stdout.log; kill $PID 2>/dev/null; exit 9; fi
# health 200 早于 CommandLineRunner 的 backfill/目录初始化完成；静置避免登录写 last_login 时撞 SQLite 写锁
sleep 5

# 3) 登录（LoginResponse 字段是 data.accessToken）；偶发 SQLITE_BUSY 时重试
TOKEN=""
for attempt in 1 2 3; do
  LOGIN=$(curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/auth/login" \
    -H 'Content-Type: application/json' -d '{"username":"admin","password":"Smoke@2026"}')
  TOKEN=$(printf '%s' "$LOGIN" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('accessToken',''))" 2>/dev/null)
  if [ -n "$TOKEN" ]; then break; fi
  echo "login attempt $attempt failed: ${LOGIN:0:180}"; sleep 3
done
echo "token len=${#TOKEN}"
if [ -z "$TOKEN" ]; then echo "FAIL: 登录未拿到 token"; kill $PID 2>/dev/null; exit 9; fi

cat > body_one_day.json <<'JSON'
{
  "mode":"rule","gradeOrder":["高一"],"startDate":"2026-09-20","days":1,
  "defaultDurationMinutes":30,"defaultIntervalMinutes":5,"heatMinutes":6,
  "fieldPerAthleteMinutes":3,"max_attempts":1,"heatStagger":false,
  "dayConfigs":[{"day":1,"date":"2026-09-20","slots":[{"key":"AM","name":"上午","start":"08:00","end":"18:00"}]}]
}
JSON
cat > body_two_days.json <<'JSON'
{
  "mode":"rule","gradeOrder":["高一"],"startDate":"2026-09-20","days":2,
  "defaultDurationMinutes":30,"defaultIntervalMinutes":5,"heatMinutes":6,
  "fieldPerAthleteMinutes":3,"max_attempts":1,"heatStagger":false,
  "dayConfigs":[
    {"day":1,"date":"2026-09-20","slots":[{"key":"AM","name":"上午","start":"08:00","end":"18:00"}]},
    {"day":2,"date":"2026-09-21","slots":[{"key":"AM","name":"上午","start":"08:00","end":"18:00"}]}
  ]
}
JSON

cat > body_unlimited.json <<'JSON'
{
  "mode":"rule","gradeOrder":["高一"],"startDate":"2026-09-20","days":0,
  "defaultDurationMinutes":30,"defaultIntervalMinutes":5,"heatMinutes":6,
  "fieldPerAthleteMinutes":3,"max_attempts":1,"heatStagger":false,
  "dayConfigs":[{"day":1,"date":"2026-09-20","slots":[{"key":"AM","name":"上午","start":"08:00","end":"18:00"}]}]
}
JSON
cat > body_minimize.json <<'JSON'
{
  "mode":"rule","gradeOrder":["高一"],"startDate":"2026-09-20","days":-1,
  "defaultDurationMinutes":30,"defaultIntervalMinutes":5,"heatMinutes":6,
  "fieldPerAthleteMinutes":3,"max_attempts":1,"heatStagger":false,
  "dayConfigs":[{"day":1,"date":"2026-09-20","slots":[{"key":"AM","name":"上午","start":"08:00","end":"18:00"}]}]
}
JSON

run_auto () {
  curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/schedule/auto" \
    -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
    -d @"$2" -o "auto_$1.json"
  echo "[$1] auto bytes=$(wc -c < auto_$1.json 2>/dev/null)"
}

# ===== 场景 A：常规单跑道 =====
python3 - <<'PY'
import sqlite3
c = sqlite3.connect("sports_meet.db")
c.execute("DELETE FROM venue WHERE code='SMK-TB'")
c.commit(); print("[A] 仅保留 SMK-TA（单跑道）"); c.close()
PY
run_auto A body_one_day.json

# ===== 场景 B：罕见的双跑道 =====
python3 - <<'PY'
import sqlite3
c = sqlite3.connect("sports_meet.db")
FIXED = '2026-09-01 08:00:00'
c.execute("INSERT INTO venue(id,code,name,type,parallel_max,capacity,enabled,sort_order,created_at,updated_at) "
          "VALUES(9202,'SMK-TB','冒烟跑道B','track',8,8,1,2,?,?)", (FIXED, FIXED))
c.commit(); print("[B] 加入 SMK-TB（双跑道）"); c.close()
PY
run_auto B body_one_day.json

# ===== 场景 C：径田共享运动员 + 两天赛程 =====
python3 - <<'PY'
import sqlite3
c = sqlite3.connect("sports_meet.db"); cur = c.cursor(); FIXED = '2026-09-01 08:00:00'
for eid, name, code in [(9305, '冒烟跳远', 'SMK-LJ'), (9306, '冒烟铅球', 'SMK-SP')]:
    cur.execute("""INSERT INTO event(id,name,code,track,lane_count,gender_limit,grade_group,
        category,need_heats,occupies_track,is_enabled,sort_order,concurrency,max_participants,
        default_lanes,created_at,updated_at,per_batch_minutes,max_duration_minutes)
        VALUES(?,?,?,0,8,'M','高一','田赛',0,0,1,?,3,100,8,?,?,3,60)""",
        (eid, name, code, eid - 9300, FIXED, FIXED))
# 田赛与径赛共享前 16 名运动员：跳远共享 100 米选手，铅球共享 200 米选手
for eid, first in [(9305, 9401), (9306, 9409)]:
    for j in range(8):
        cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,created_at,updated_at,
            registration_time,team,team_no,source) VALUES(?,?,?,'approved',?,?,?,0,0,'manual')""",
            (9500 + eid * 10 + j, first + j, eid, FIXED, FIXED, FIXED))
cur.execute("""UPDATE event SET team=0,team_members=0,draw_lots=0,fun_sports=0,cooperative=0,
      advance_count=8,rank_order=0,max_per_heat=8,scoring_type='global',advance_percent=NULL,
      group_size=8,bundle_group=NULL,referees_per_group=0,interval_minutes=5,
      schedule_mode=NULL,distance_type=NULL,default_venue=NULL,default_venue_code=NULL
    WHERE id IN (9305,9306)""")
c.commit(); print("[C] 加入田赛 2 项，与径赛共享 16 名运动员，赛程跨 2 天"); c.close()
PY
run_auto C body_two_days.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/arrange/conflicts" \
  -H "Authorization: Bearer $TOKEN" -o conflicts_C.json
echo "[C] conflicts bytes=$(wc -c < conflicts_C.json 2>/dev/null)"

# ===== 场景 D/E：days=0 不限 / days=-1 尽可能减少，必须把无约束口径交给算法 =====
run_auto D body_unlimited.json
run_auto E body_minimize.json

# ===== 场景 F：标准几组几道——6 人报名 / 8 跑道，不满员组两边道不选 =====
python3 - <<'PY'
import sqlite3
c = sqlite3.connect("sports_meet.db"); cur = c.cursor(); FIXED = '2026-09-01 08:00:00'
cur.execute("""INSERT INTO event(id,name,code,track,lane_count,gender_limit,grade_group,
    category,need_heats,occupies_track,is_enabled,sort_order,concurrency,max_participants,
    default_lanes,max_per_heat,created_at,updated_at)
    VALUES(9307,'冒烟60米','SMK-60',1,8,'M','高一','径赛',0,0,1,7,8,100,8,8,?,?)""", (FIXED, FIXED))
cur.execute("""UPDATE event SET team=0,team_members=0,draw_lots=0,fun_sports=0,cooperative=0,
    advance_count=8,rank_order=0,group_size=8,scoring_type='global',advance_percent=NULL,
    bundle_group=NULL,referees_per_group=0,per_batch_minutes=NULL,interval_minutes=5,
    max_duration_minutes=NULL,schedule_mode=NULL,distance_type=NULL,
    default_venue=NULL,default_venue_code=NULL WHERE id=9307""")
for j in range(1, 7):
    aid = 9480 + j
    cid = 9700 + j
    # 每人不同班级：避免「同组不同班」硬约束把 6 人拆成 6 组（那样验证的就不是不满员组道次）
    cur.execute("""INSERT INTO class_info(id,code,name,grade,grade_order,class_order,
        is_participating,student_count,created_at,updated_at)
        VALUES(?,?,?,?,1,?,1,1,?,?)""",
        (cid, f"SMKC{j}", f"SMK-C{j}", '高一', j, FIXED, FIXED))
    cur.execute("""INSERT INTO athlete(id,name,number,gender,grade,status,graduated,class_info_id,created_at,updated_at)
                   VALUES(?,?,?,?,?,?,0,?,?,?)""",
                (aid, f"SMK-B{aid-9480:02d}", f"SMK-B{aid-9480:02d}", 'M', '高一', 'active',
                 cid, FIXED, FIXED))
    cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,created_at,updated_at,
        registration_time,team,team_no,source) VALUES(?,?,?,'approved',?,?,?,0,0,'manual')""",
        (96000 + j, aid, 9307, FIXED, FIXED, FIXED))
c.commit(); print("[F] 加入 6 人 / 8 跑道项目 SMK-60"); c.close()
PY
run_auto F body_one_day.json

# ===== 统一断言（固定数据与固定字段，不使用模糊文本） =====
python3 - <<'PY'
import json, sqlite3, sys, os
rc = 0
def fail(tag, msg):
    global rc
    print(f"FAIL [{tag}]:", msg); rc = 1
def ok(tag, msg): print(f"==> [{tag} PASS]", msg)
def to_min(t):
    if not t: return None
    h, m = str(t).split(':')[:2]
    return int(h) * 60 + int(m)
def load(tag):
    d = json.load(open(f"auto_{tag}.json", encoding="utf-8"))
    return d.get("data", d)
def items(tag):
    return [x for x in load(tag).get("items", []) if x.get("eventId", 0) >= 9301]
def rows(ev):
    return [(to_min(x["startTime"]), to_min(x["endTime"]), x["eventName"], x.get("venue"), x.get("day"))
            for x in ev if x.get("startTime") and x.get("endTime")]
def max_overlap(iv):
    return max((1 + sum(1 for j in range(len(iv))
                        if i != j and iv[i][0] < iv[j][1] and iv[j][0] < iv[i][1])
                for i in range(len(iv))), default=0)

# ---- A：单跑道严格串行 ----
dA = load("A"); feasA = dA.get("feasibility", {})
tsA = feasA.get("track", {}).get("slots"); fsA = feasA.get("field", {}).get("slots")
print(f"[A] track.slots={tsA} field.slots={fsA} mode={dA.get('mode')}")
if tsA != 1: fail("A1", f"单跑道 trackSlots={tsA}，应为 1")
else: ok("A1", "单跑道 trackSlots=1（parallelMax=8 未被误当并发位）")
if fsA != 3: fail("A2", f"田赛 fieldSlots={fsA}，应为 3")
else: ok("A2", "田赛仍按 parallelMax=3，与径赛口径分离")
seqA = sorted(rows(items("A")))
for s, e, n, v, day in seqA:
    print(f"      A {s//60:02d}:{s%60:02d}-{e//60:02d}:{e%60:02d}  {n} @ {v}")
if len(seqA) != 4: fail("A3", f"应落库 4 个径赛项目，实际 {len(seqA)}")
else: ok("A3", "4 个径赛项目全部落库")
viol = [(seqA[i], seqA[i+1]) for i in range(len(seqA)-1) if seqA[i][1] > seqA[i+1][0]]
if viol: fail("A4", f"径赛出现时间重叠: {viol}")
else: ok("A4", "严格串行：前一项结束后才开下一项（100米完成后才 200米）")
if {v for _, _, _, v, _ in seqA} != {"冒烟跑道A"}:
    fail("A5", f"单跑道却出现多个场地: {set(v for _,_,_,v,_ in seqA)}")
else: ok("A5", "4 项全在 冒烟跑道A")
warnA = dA.get("warnings", []) or []
if any("占道冲突告警" in str(w) for w in warnA): fail("A6", f"串行却报占道冲突: {warnA}")
else: ok("A6", "无占道冲突告警")

# ---- B：双跑道，仅不同跑道之间并行 ----
dB = load("B"); feasB = dB.get("feasibility", {})
tsB = feasB.get("track", {}).get("slots")
print(f"[B] track.slots={tsB} field.slots={feasB.get('field',{}).get('slots')}")
if tsB != 2: fail("B1", f"双跑道 trackSlots={tsB}，应为 2（场地数）")
else: ok("B1", "双跑道 trackSlots=2=场地数，未取 parallelMax=8")
seqB = rows(items("B"))
for s, e, n, v, day in sorted(seqB):
    print(f"      B {s//60:02d}:{s%60:02d}-{e//60:02d}:{e%60:02d}  {n} @ {v}")
if len(seqB) != 4: fail("B2", f"应落库 4 个径赛项目，实际 {len(seqB)}")
else: ok("B2", "4 个径赛项目全部落库")
by_venue = {}
for s, e, n, v, day in seqB: by_venue.setdefault(v or "(空)", []).append((s, e))
same = max(max_overlap(iv) for iv in by_venue.values())
print(f"[B] 场地分布={ {v: len(iv) for v,iv in by_venue.items()} } 同场地最大重叠={same}")
if same > 1: fail("B3", f"同一跑道出现 {same} 项重叠（多场地也须每条跑道串行）")
else: ok("B3", "每条跑道同刻最多 1 项")
gmax = max_overlap([x for iv in by_venue.values() for x in iv])
print(f"[B] 全局同时段最多径赛项目={gmax} (trackSlots=2)")
if gmax > 2: fail("B4", f"全局并发 {gmax} > 场地数 2")
else: ok("B4", "全局并发不超过场地数 2")
if len(by_venue) < 2: fail("B5", f"4 项只用了 {len(by_venue)} 条跑道")
else: ok("B5", f"4 项分布到 {len(by_venue)} 条跑道")
warnB = dB.get("warnings", []) or []
if any("占道冲突告警" in str(w) for w in warnB): fail("B6", f"不同跑道合法并行被误报: {warnB}")
else: ok("B6", "不同跑道的合法并行不再被误报占道冲突")

# ---- C：径田兼项 + 跨天不得误报严重冲突 ----
dC = load("C")
seqC = rows(items("C"))
days = sorted({x[4] for x in seqC})
print(f"[C] 落库 {len(seqC)} 项，覆盖 day={days}")
if len(seqC) != 6: fail("C1", f"应落库 6 项（4 径赛 + 2 田赛），实际 {len(seqC)}")
else: ok("C1", "4 径赛 + 2 田赛全部落库")
if len(days) != 2: fail("C2", f"2 天赛程应覆盖 day=1/2，实际 {days}")
else: ok("C2", "赛程覆盖两天（跨天场景成立）")
conf = json.load(open("conflicts_C.json", encoding="utf-8"))
data = conf.get("data", conf)
summary = data.get("summary", {})
blocker = summary.get("blocker")
severe = [x for x in data.get("list", []) if x.get("severity") == "严重"]
print(f"[C] conflicts summary={summary}")
if blocker != 0: fail("C3", f"径田共享运动员/跨天出现严重兼项冲突 blocker={blocker}")
else: ok("C3", "严重兼项冲突 blocker=0（径田可顺延 + 跨天隔离生效）")
if severe: fail("C4", f"兼项清单出现严重级别条目: {severe[:2]}")
else: ok("C4", "兼项清单无「严重」条目")

# ---- D/E：0/-1 的无约束口径必须真实到达算法 ----
dD = load("D"); dE = load("E")
print(f"[D] dayMode={dD.get('dayMode')} maxDays={dD.get('maxDays')} estimatedDays={dD.get('estimatedDays')}")
if dD.get("dayMode") != "unlimited" or dD.get("maxDays", 0) <= 1:
    fail("D1", f"days=0 未被识别为无时间约束: dayMode={dD.get('dayMode')} maxDays={dD.get('maxDays')}")
else: ok("D1", "days=0 → unlimited，自动放宽天数交给算法")
daysD = sorted({x[4] for x in rows(items("D"))})
if len(daysD) < 2: fail("D2", f"days=0 下共享运动员项目仍未错开到不同天: {daysD}")
else: ok("D2", f"无时间约束下项目分散到 {daysD}")
print(f"[E] dayMode={dE.get('dayMode')} maxDays={dE.get('maxDays')}")
if dE.get("dayMode") != "minimize" or dE.get("maxDays", 0) <= 1:
    fail("E1", f"days=-1 未被识别为尽可能减少: dayMode={dE.get('dayMode')} maxDays={dE.get('maxDays')}")
else: ok("E1", "days=-1 → minimize（自动推算 + 放大跨天惩罚）")

# ---- F：6 人 / 8 跑道，不满员组两边道不选 ----
con = sqlite3.connect("sports_meet.db")
lanesF = sorted({int(r[0]) for r in con.execute(
    "SELECT DISTINCT lane FROM arrangement WHERE event_id=9307 AND lane IS NOT NULL")})
con.close()
print(f"[F] 6 人 / 8 跑道实际占用道次={lanesF}")
if lanesF != [2, 3, 4, 5, 6, 7]:
    fail("F1", f"标准分道应占 2/3/4/5/6/7 道（空出两边 1/8），实际 {lanesF}")
else: ok("F1", "不满员组从中间向两翼排，两边道不选")

# ---- 日志中的并发口径 ----
hit_a = hit_b = False
for path in ["data/logs/sports.log", "smoke_stdout.log"]:
    if not os.path.exists(path): continue
    raw = open(path, "rb").read()
    for enc in ("utf-8", "gbk"):
        try: txt = raw.decode(enc)
        except UnicodeDecodeError: continue
        hit_a |= "径赛 1 位并发" in txt
        hit_b |= "径赛 2 位并发" in txt
if not hit_a: fail("LOG-A", "日志未出现『径赛 1 位并发』")
else: ok("LOG-A", "编排日志：径赛 1 位并发")
if not hit_b: fail("LOG-B", "日志未出现『径赛 2 位并发』")
else: ok("LOG-B", "编排日志：径赛 2 位并发")

print("SMOKE_RESULT_RC =", rc)
sys.exit(rc)
PY
RC=$?
kill $PID 2>/dev/null
wait $PID 2>/dev/null

# 4) 清理 + 真实库字节级复核
cd "$TMP" || true
rm -rf "$RUN" 2>/dev/null
REAL_DB_MD5_AFTER=$(md5sum "$REAL_DB" | awk '{print $1}')
echo "real DB md5 before=$REAL_DB_MD5_BEFORE after=$REAL_DB_MD5_AFTER"
if [ "$REAL_DB_MD5_BEFORE" != "$REAL_DB_MD5_AFTER" ]; then
  echo "FAIL: 真实 DB 被改动（隔离失效）"; RC=1
else
  echo "==> [DB PASS] 真实 DB 字节级未改动"
fi
echo "EXIT_RC=$RC"
exit $RC
