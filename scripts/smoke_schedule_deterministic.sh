#!/usr/bin/env bash
# 确定性真实 jar 冒烟：径赛串行 / 多场地并行 / 径田可顺延与跨天不误报
#
# 数据全部为固定 fixture（固定 ID、名称、编号、时间），不使用随机数、不使用 datetime('now')：
#   场地   SMK-TA(冒烟跑道A) / SMK-TB(冒烟跑道B) / SMK-FA(冒烟田赛区)
#   项目   SMK-100/200/400/800（径赛）、SMK-LJ/SMK-SP（田赛）
#   运动员 SMK-A01..SMK-A32，径赛四项目互不相交；田赛与径赛共享前 16 人，用于验证径田语义
#   时间   注册时间固定 2026-09-01 08:00:00，比赛日固定 2026-09-20 / 2026-09-21
#
# 多个场景共用一个 jar 进程（隔离运行目录 + DB 副本，真实库零改动）：
#   A 单跑道：100/200/400/800 米严格串行（前一项结束后才开下一项）
#   B 双跑道：仅不同跑道之间才并行，每条跑道同刻仍只有 1 项；全局并发 <= 场地数
#   C 径田兼项 + 跨天：共享运动员的径赛/田赛不得产生「严重」兼项冲突
#   D/E days=0/-1：无时间约束口径真实到达算法
#   F 6 人 / 8 道：不满员组两边道不选
#   G 固定重叠的径赛+田赛：不叫严重，但必须有显式「径赛优先、田赛后放」标记
#   H 人数统计 Excel 插更：上报人数覆盖逐条累计，每组需要人数重算几组几道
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
JAR="${SMOKE_JAR:-$ROOT_W/sports-backend/target/sports-2.9.10.jar}"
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
        cur.execute("INSERT INTO athlete(id,name,number,gender,grade,status,graduated,meet_id,created_at,updated_at) "
                    "VALUES(?,?,?,?,?,?,0,1,?,?)",
                    (aid, f"SMK-A{aid-9400:02d}", f"SMK-A{aid-9400:02d}", 'M', '高一', 'active', FIXED, FIXED))
def enroll(eid, first_aid):
    for j in range(8):
        cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,meet_id,created_at,updated_at,registration_time,
            team,team_no,source) VALUES(?,?,?,'approved',1,?,?,?,0,0,'manual')""",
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

# 3) 登录（3.1 起 JWT 只走 HttpOnly Cookie，写请求需带 X-Requested-With）；偶发 SQLITE_BUSY 时重试
LOGIN_OK=0
for attempt in 1 2 3; do
  LOGIN=$(curl -s --noproxy '*' -c cookie.txt -X POST "http://127.0.0.1:$PORT/api/auth/login" \
    -H 'Content-Type: application/json' -H 'X-Requested-With: XMLHttpRequest' \
    -d '{"username":"admin","password":"Smoke@2026"}')
  if grep -q 'sports_access_token' cookie.txt 2>/dev/null; then LOGIN_OK=1; break; fi
  echo "login attempt $attempt failed: ${LOGIN:0:180}"; sleep 3
done
if [ "$LOGIN_OK" != "1" ]; then echo "FAIL: 登录未拿到 HttpOnly Cookie"; kill $PID 2>/dev/null; exit 9; fi
echo "login OK (HttpOnly Cookie)"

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
    -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -H 'Content-Type: application/json' \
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
        cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,meet_id,created_at,updated_at,
            registration_time,team,team_no,source) VALUES(?,?,?,'approved',1,?,?,?,0,0,'manual')""",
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
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o conflicts_C.json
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
        is_participating,student_count,meet_id,created_at,updated_at)
        VALUES(?,?,?,?,1,?,1,1,1,?,?)""",
        (cid, f"SMKC{j}", f"SMK-C{j}", '高一', j, FIXED, FIXED))
    cur.execute("""INSERT INTO athlete(id,name,number,gender,grade,status,graduated,class_info_id,meet_id,created_at,updated_at)
                   VALUES(?,?,?,?,?,?,0,?,1,?,?)""",
                (aid, f"SMK-B{aid-9480:02d}", f"SMK-B{aid-9480:02d}", 'M', '高一', 'active',
                 cid, FIXED, FIXED))
    cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,meet_id,created_at,updated_at,
        registration_time,team,team_no,source) VALUES(?,?,?,'approved',1,?,?,?,0,0,'manual')""",
        (96000 + j, aid, 9307, FIXED, FIXED, FIXED))
c.commit(); print("[F] 加入 6 人 / 8 跑道项目 SMK-60"); c.close()
PY
# F 场景显式指定 PERFORMANCE 道次策略（默认 REGISTRATION 为顺序道 1..n）
python3 -c '
import json
d=json.load(open("body_one_day.json",encoding="utf-8"))
d["ruleLanePolicy"]="performance"
json.dump(d,open("body_f.json","w",encoding="utf-8"),ensure_ascii=False)
'
run_auto F body_f.json

# ===== 场景 H1：人数累计口径（班主任逐条上报，未插更） =====
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/registrations/headcount-plan" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o headcount_before.json

# ===== 场景 H2：人数统计 Excel 插更（按项目编码更新，不是整行跳过） =====
# 用标准库直接生成最小 xlsx（不依赖 openpyxl）：表头「项目编码/每组需要人数/上报人数」
python3 - <<'PY'
def c(ref, text):
    return f'<c r="{ref}" t="inlineStr"><is><t>{text}</t></is></c>'
rows = [['项目编码', '每组需要人数', '上报人数'], ['SMK-60', '4', '10']]
body = ''.join('<row r="%d">%s</row>' % (i, ''.join(c(chr(65+j)+str(i), v) for j, v in enumerate(row)))
               for i, row in enumerate(rows, 1))
ns = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
sheet = f'<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="{ns}"><sheetData>{body}</sheetData></worksheet>'
ct = ('<?xml version="1.0" encoding="UTF-8"?>'
      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
      '<Default Extension="xml" ContentType="application/xml"/>'
      '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
      '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
      '</Types>')
rels = ('<?xml version="1.0" encoding="UTF-8"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
        '</Relationships>')
wb = (f'<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="{ns}" '
      'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
      '<sheets><sheet name="人数统计" sheetId="1" r:id="rId1"/></sheets></workbook>')
wbr = ('<?xml version="1.0" encoding="UTF-8"?>'
       '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
       '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>'
       '</Relationships>')
import zipfile
with zipfile.ZipFile('headcount.xlsx', 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('[Content_Types].xml', ct)
    z.writestr('_rels/.rels', rels)
    z.writestr('xl/workbook.xml', wb)
    z.writestr('xl/_rels/workbook.xml.rels', wbr)
    z.writestr('xl/worksheets/sheet1.xml', sheet)
print('[H2] 生成固定人数统计 xlsx: SMK-60 / 每组4人 / 上报10人')
PY
curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/excel/import-multi" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -F "files=@headcount.xlsx" -o excel_import.json
echo "[H2] import bytes=$(wc -c < excel_import.json 2>/dev/null)"
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/registrations/headcount-plan" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o headcount_after.json

# ===== 场景 G：固定重叠的径赛 + 田赛，验证「不严重但显式标记」 =====
python3 - <<'PY'
import sqlite3
c = sqlite3.connect("sports_meet.db"); cur = c.cursor(); F = '2026-09-01 08:00:00'
for eid, name, code, track in [(9308,'SMK标记径赛','SMK-GT',1),(9309,'SMK标记田赛','SMK-GF',0)]:
    cur.execute("""INSERT INTO event(id,name,code,track,lane_count,gender_limit,grade_group,category,
        need_heats,occupies_track,is_enabled,sort_order,concurrency,max_participants,default_lanes,
        max_per_heat,created_at,updated_at) VALUES(?,?,?,?,8,'M','高一',?,0,0,1,?,2,100,8,8,?,?)""",
        (eid, name, code, track, '径赛' if track else '田赛', eid-9300, F, F))
cur.execute("""UPDATE event SET team=0,team_members=0,draw_lots=0,fun_sports=0,cooperative=0,
    advance_count=8,rank_order=0,group_size=8,scoring_type='global',advance_percent=NULL,
    bundle_group=NULL,referees_per_group=0,interval_minutes=5,schedule_mode=NULL,distance_type=NULL,
    default_venue=NULL,default_venue_code=NULL,per_batch_minutes=NULL,max_duration_minutes=NULL
    WHERE id IN (9308,9309)""")
cur.execute("""INSERT INTO athlete(id,name,number,gender,grade,status,graduated,class_info_id,meet_id,created_at,updated_at)
    VALUES(9491,'SMK-G01','SMK-G01','M','高一','active',0,9701,1,?,?)""", (F, F))
for eid in (9308, 9309):
    cur.execute("""INSERT INTO registration(id,athlete_id,event_id,status,meet_id,created_at,updated_at,
        registration_time,team,team_no,source) VALUES(?,?,?,'approved',1,?,?,?,0,0,'manual')""",
        (97000+eid, 9491, eid, F, F, F))
# 固定重叠：径赛 09:00-09:30，田赛 09:10-09:40，同在 day=1
for eid, sid, st, en, venue in [(9308,98001,'09:00','09:30','冒烟跑道A'),
                                 (9309,98002,'09:10','09:40','冒烟田赛区')]:
    cur.execute("""INSERT INTO event_schedule(id,event_id,day,schedule_date,start_time,end_time,
        duration_minutes,time_slot,grade,venue,sort_order,created_at,updated_at)
        VALUES(?,?,1,'2026-09-20',?,?,30,'AM','高一',?,1,?,?)""", (sid,eid,st,en,venue,F,F))
    cur.execute("""INSERT INTO arrangement(id,athlete_id,event_id,heat,lane,grade,gender,is_manual,
        qualified,version,created_at,updated_at) VALUES(?,?,?,1,?,'高一','M',0,0,0,?,?)""",
        (99000+eid, 9491, eid, 4 if eid==9308 else 1, F, F))
c.commit(); print('[G] 固定重叠赛程：SMK-G01 径赛 09:00-09:30 / 田赛 09:10-09:40'); c.close()
PY
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/arrange/conflicts" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o conflicts_G.json
echo "[G] conflicts bytes=$(wc -c < conflicts_G.json 2>/dev/null)"

# ===== I/J：新届统计必须归零 + 班级软删后同名重建（issue #1） =====
# 旧届（seed 报名由 MeetBackfillInitializer 回填 meet_id）统计应先有数据
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/statistics/registration" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o stats_before.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/statistics/todo" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o todo_before.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/meets/active" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o meet_active_before.json
# 新建一个当前届：新届没有任何报名，五项统计必须全部为 0
curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/meets" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -H 'Content-Type: application/json' \
  -d '{"edition":99,"season":"春季","year":2030,"active":true}' -o meet_new.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/statistics/registration" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o stats_after.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/statistics/todo" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o todo_after.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/arrange/multi-event?limit=1" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o multi_after.json
# 取一个已有班级：删掉（软删）后用同名同编码重建，验证不再撞唯一索引 500
# 先切回第 1 届（新届无班级数据，否则拿到空列表）
curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/meets/1/activate" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o meet_reactivate.json
curl -s --noproxy '*' "http://127.0.0.1:$PORT/api/classes?page=1&size=200" \
  -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o classes_before.json
echo "[J] reactivate=$(head -c 120 meet_reactivate.json) classes=$(head -c 160 classes_before.json)"
python3 - <<'PY'
import json
d = json.load(open('classes_before.json', encoding='utf-8'))
data = d.get('data', d)
rows = data.get('list', data.get('content', [])) if isinstance(data, dict) else data
if rows:
    c = rows[0]
    payload = {k: c.get(k) for k in ('name', 'code', 'grade') if c.get(k) is not None}
    json.dump(payload, open('class_revive_payload.json', 'w', encoding='utf-8'), ensure_ascii=False)
    open('class_revive_id.txt', 'w').write(str(c['id']))
else:
    open('class_revive_id.txt', 'w').write('')
PY
CID=$(cat class_revive_id.txt 2>/dev/null || echo '')
if [ -n "$CID" ]; then
  curl -s --noproxy '*' -X DELETE "http://127.0.0.1:$PORT/api/classes/$CID" \
    -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -o class_delete.json
  curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/classes" \
    -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' -H 'Content-Type: application/json' \
    --data-binary @class_revive_payload.json -o class_recreate.json
else
  echo '{}' > class_delete.json; echo '{}' > class_recreate.json
fi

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

# ---- G：固定径田重叠，不叫严重但必须有显式标记 ----
gdata = json.load(open("conflicts_G.json", encoding="utf-8"))
gdata = gdata.get("data", gdata)
gmine = [x for x in gdata.get("list", []) if x.get("athleteName") == "SMK-G01"]
print(f"[G] SMK-G01 冲突条目={len(gmine)}")
if not gmine: fail("G1", "固定重叠的径田兼项未被列出（检测链路失效）")
else: ok("G1", "固定重叠的径田兼项被检出")
gseq = [x for x in gmine if x.get("severity") == "可顺延" and x.get("sequenced") is True
        and "径赛优先、田赛后放" in str(x.get("marker", "")) and x.get("type") == "径田可顺延"]
if not gseq: fail("G2", f"缺少显式「径赛优先、田赛后放」可顺延标记: {gmine[:2]}")
else: ok("G2", "标记为可顺延 + 径田可顺延 + 显式文案（非严重）")
gsevere = [x for x in gmine if x.get("severity") == "严重"]
if gsevere: fail("G3", f"径田兼项被误判为严重冲突: {gsevere[:2]}")
else: ok("G3", "径田兼项不计入严重冲突")
gsum = gdata.get("summary", {})
invariant = (gsum.get("blocker", 0) + gsum.get("warn", 0) + gsum.get("sequenced", 0) == gsum.get("total", -1))
if not invariant or gsum.get("sequenced", 0) < 1:
    fail("G4", f"汇总未单列可顺延或 total 不守恒: {gsum}")
else: ok("G4", f"汇总单列可顺延且 total=blocker+warn+sequenced: {gsum}")

# ---- H：人数累计与人数统计 Excel 插更 ----
def event_plan(path, eid=9307):
    d = json.load(open(path, encoding="utf-8"))
    d = d.get("data", d)
    return next((x for x in d.get("events", []) if x.get("eventId") == eid), {})
hb = event_plan("headcount_before.json")
print(f"[H-before] {hb}")
if hb.get("approvedCount") == 6 and hb.get("effectiveCount") == 6 \
        and hb.get("countSource") == "class_teacher_upload" and hb.get("heats") == 1 \
        and hb.get("usedLanes") == [2,3,4,5,6,7]:
    ok("H1", "班主任逐条上报累计 6 人 → 1 组，8 道空出两边 1/8 道")
else: fail("H1", f"上报累计口径不符: {hb}")
imp = json.load(open("excel_import.json", encoding="utf-8"))
impd = imp.get("data", imp)
imsum = impd.get("summary", {})
print(f"[H-import] {imsum}")
if imsum.get("imported", 0) < 1: fail("H2", f"人数统计 Excel 插更未生效: {imsum}")
else: ok("H2", "人数统计 Excel 按项目编码插更成功（未整行跳过）")
ha = event_plan("headcount_after.json")
print(f"[H-after] {ha}")
if ha.get("reportedHeadcount") == 10 and ha.get("effectiveCount") == 10 \
        and ha.get("countSource") == "excel_headcount" and ha.get("neededPerHeat") == 4 \
        and ha.get("lanesPerHeat") == 4 and ha.get("heats") == 3 \
        and ha.get("usedLanes") == [4,5] and ha.get("emptyEdgeLanes") == 6:
    ok("H3", "插更后 10 人 / 每组 4 人 / 8 道 → 3 组，末组 4/5 道，两边道不选")
else: fail("H3", f"插更后的几组几道口径不符: {ha}")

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

# ---- I：新届统计口径（不得把上一届数字带过来） ----
def jload(name):
    x = json.load(open(name, encoding='utf-8'))
    return x.get('data', x)
sb, sa = jload('stats_before.json'), jload('stats_after.json')
ma = jload('multi_after.json')
mb = jload('meet_active_before.json')
mn = jload('meet_new.json')
print(f"[I-before] active={mb.get('id') if isinstance(mb, dict) else mb} regs={sb.get('totalRegistrations')}")
print(f"[I-after]  active={mn.get('id') if isinstance(mn, dict) else mn} regs={sa.get('totalRegistrations')}")
same = isinstance(mb, dict) and isinstance(mn, dict) and mb.get('id') == mn.get('id')
if same: fail('I0', '新建的届没有成为当前届，后续断言无效')
else: ok('I0', '新届已成为当前届')
if sb.get('totalRegistrations', 0) < 1: fail('I1', '旧届统计基线为 0，无法证明统计确实按届切换')
else: ok('I1', f"旧届有报名基线 {sb.get('totalRegistrations')}")
zero_keys = ('totalRegistrations', 'totalClasses', 'totalAthletes', 'totalEvents')
bad = {k: sa.get(k) for k in zero_keys if sa.get(k, 0) != 0}
if bad: fail('I2', f'新届统计未归零: {bad} / {sa}')
else: ok('I2', '新届四项统计全部为 0（班级/运动员/项目按本届报名口径）')
if ma.get('multiEventAthletes', 0) != 0: fail('I3', f"新届兼项运动员未归零: {ma.get('multiEventAthletes')}")
else: ok('I3', '新届兼项运动员为 0')

# ---- K：待办同样按当前届，新届不得继承旧届的未编排项目 ----
tb, ta = jload('todo_before.json'), jload('todo_after.json')
todo_keys = ('pendingRegistrations', 'unarrangedEvents', 'pendingScores')
tbase = sum(tb.get(k, 0) or 0 for k in todo_keys)
tbad = {k: ta.get(k) for k in todo_keys if ta.get(k, 0) != 0}
print(f"[K-before] todo={ {k: tb.get(k) for k in todo_keys} }")
print(f"[K-after]  todo={ {k: ta.get(k) for k in todo_keys} }")
if tbase < 1: fail('K0', '旧届待办基线为 0，无法证明待办确实按届切换')
else: ok('K0', f'旧届有待办基线 {tbase}')
if tbad: fail('K1', f'新届待办未归零: {tbad}')
else: ok('K1', '新届三项待办全部为 0（工作台建议回到第 1 步）')

# ---- J：软删后同名同编码重建（issue #1） ----
cr = jload('class_recreate.json')
cdel = jload('class_delete.json')
if not isinstance(cr, dict) or not cr.get('id'):
    fail('J1', f'软删后重建班级失败（唯一索引冲突仍存在）: {cr}')
else: ok('J1', f"软删后同名重建成功，复用 id={cr.get('id')} name={cr.get('name')}")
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
