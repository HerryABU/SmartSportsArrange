#!/usr/bin/env bash
# Excel 生成/导入端到端检查：隔离运行目录 + DB 副本，真实库零改动
# 适配：3.2.1 jar、HttpOnly Cookie 认证 + X-Requested-With 头、运动项目表额外别名库与固定列映射
set -u
ROOT="/c/Users/QBZ95/Desktop/tools/codes/sports"
ROOT_W="C:/Users/QBZ95/Desktop/tools/codes/sports"
JAR="$ROOT_W/sports-backend/target/sports-3.2.1.jar"
REAL_DB="$ROOT/sports-backend/sports_meet.db"
MD5_BEFORE=$(md5sum "$REAL_DB" | awk '{print $1}')
export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.10.7-hotspot"
TMP="/c/Users/QBZ95/AppData/Local/Temp"
RUN="$TMP/excel_e2e_$$"
PORT=18913
RC=0
HASH='$2a$10$tlN0NOmP3lnE2eUiBF/FH.SoapHvER6z1rpabuE0BHmWxu87C2.3C'

ok(){ echo "  PASS $1"; }
bad(){ echo "  FAIL $1"; RC=1; }

echo "== Excel 端到端检查 =="
rm -rf "$RUN" 2>/dev/null
mkdir -p "$RUN/data/logs"
cp -p "$REAL_DB" "$RUN/sports_meet.db"
for f in app-config.json installed.flag setup-config.json; do cp -p "$ROOT/sports-backend/data/$f" "$RUN/data/" 2>/dev/null || true; done
cd "$RUN" || exit 9

SMOKE_HASH="$HASH" python3 - <<'PY'
import os, sqlite3
c=sqlite3.connect('sports_meet.db'); cur=c.cursor()
cur.execute("UPDATE sys_user SET password=? WHERE username='admin'", (os.environ['SMOKE_HASH'],))
cur.execute("DELETE FROM registration WHERE event_id IN (SELECT id FROM event WHERE code IN ('EX410','EX412','EXA1','EXF1'))")
cur.execute("DELETE FROM event WHERE code IN ('EX410','EX412','EXA1','EXF1')")
c.commit(); c.close()
print('  seed: admin 密码固定, 清理 EX410/EX412/EXA1/EXF1')
PY

"$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -jar "$JAR" --app.port=$PORT --app.host=127.0.0.1 > smoke_stdout.log 2>&1 &
PID=$!
READY=0
for i in $(seq 1 60); do
  CODE=$(curl -s --noproxy '*' -o /dev/null -w "%{http_code}" "http://127.0.0.1:$PORT/api/system/health" 2>/dev/null)
  if [ "$CODE" = "200" ]; then READY=1; break; fi
  sleep 2
done
if [ "$READY" != "1" ]; then echo "FAIL: jar 未就绪"; tail -25 smoke_stdout.log; kill $PID 2>/dev/null; exit 9; fi
sleep 5

# 登录：HttpOnly Cookie 会话（写请求必须带 X-Requested-With）
LOGIN_OK=0
for attempt in 1 2 3; do
  curl -s --noproxy '*' -c cookie.txt -X POST "http://127.0.0.1:$PORT/api/auth/login" \
    -H 'Content-Type: application/json' -H 'X-Requested-With: XMLHttpRequest' \
    -d '{"username":"admin","password":"Smoke@2026"}' -o login.json 2>/dev/null
  if grep -q 'sports_access_token' cookie.txt 2>/dev/null; then LOGIN_OK=1; break; fi
  sleep 3
done
if [ "$LOGIN_OK" != "1" ]; then echo "FAIL: 登录失败"; head -c 300 login.json 2>/dev/null; kill $PID 2>/dev/null; exit 9; fi
echo "  登录 OK (HttpOnly Cookie 会话)"
# 统一请求头：Cookie + X-Requested-With
req_auth() { curl -s --noproxy '*' -b cookie.txt -H 'X-Requested-With: XMLHttpRequest' "$@"; }

# ---------- 1) 模板生成 ----------
echo "[1] 模板生成"
for spec in "headcount:tpl_headcount.xlsx" "multiworkbook:tpl_multi.xlsx" "eventsimple:tpl_eventsimple.xlsx"; do
  TYPE="${spec%%:*}"; FILE="${spec##*:}"
  CODE=$(curl -s --noproxy '*' -o "$FILE" -w "%{http_code}" "http://127.0.0.1:$PORT/api/excel/template/$TYPE")
  if [ "$CODE" = "200" ]; then ok "下载 $TYPE ($(wc -c < "$FILE") bytes)"; else bad "下载 $TYPE 返回 $CODE"; fi
done

python3 - <<'PY'
import zipfile, xml.etree.ElementTree as ET, re
NS='{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'
RNS='{http://schemas.openxmlformats.org/officeDocument/2006/relationships}'
def read(path):
    z=zipfile.ZipFile(path); names=z.namelist()
    shared=[]
    if 'xl/sharedStrings.xml' in names:
        for si in ET.fromstring(z.read('xl/sharedStrings.xml')).findall(NS+'si'):
            shared.append(''.join(t.text or '' for t in si.iter(NS+'t')))
    wbx=ET.fromstring(z.read('xl/workbook.xml'))
    rels={r.get('Id'):r.get('Target') for r in ET.fromstring(z.read('xl/_rels/workbook.xml.rels'))}
    out=[]
    for s in wbx.find(NS+'sheets'):
        name=s.get('name'); target=rels[s.get(RNS+'id')]
        target=target if target.startswith('xl/') else 'xl/'+target.lstrip('/')
        root=ET.fromstring(z.read(target)); rows=[]
        for row in root.iter(NS+'row'):
            cells={}
            for c in row.findall(NS+'c'):
                col=re.match(r'[A-Z]+', c.get('r')).group(); t=c.get('t'); v=c.find(NS+'v')
                if t=='inlineStr':
                    ie=c.find(NS+'is'); val=''.join(x.text or '' for x in ie.iter(NS+'t')) if ie is not None else ''
                elif t=='s' and v is not None: val=shared[int(v.text)]
                else: val=v.text if v is not None else ''
                cells[col]=val
            rows.append(cells)
        out.append((name,rows))
    return out

def report(cond,msg):
    print(('  PASS ' if cond else '  FAIL ')+msg)
    if not cond: raise SystemExit(1)

sheets=read('tpl_headcount.xlsx')
report(len(sheets)>=2, 'headcount 模板含数据页+填写说明页')
report(sheets[0][1][0].get('A')=='项目编码' and sheets[0][1][0].get('B')=='每组需要人数' and sheets[0][1][0].get('C')=='上报人数',
       'headcount 表头 = 项目编码/每组需要人数/上报人数')
report(len(sheets[0][1])>1, 'headcount 模板带示例行')

sheets=read('tpl_multi.xlsx')
names=[n for n,_ in sheets]
report('人数统计表' in names, '多表模板含「人数统计表」页')
report(len(names)==10, '多表模板 9 业务页+1 说明页 (实际 %d)'%len(names))

sheets=read('tpl_eventsimple.xlsx')
report(any('每组人数' in (r.get('C') or '') for r in sheets[0][1]), 'eventsimple 模板 C 列 = 每组人数')
PY
[ $? -ne 0 ] && RC=1

# ---------- 2) 构造导入工作簿（真实自动映射口径 + 额外别名库 11 列） ----------
echo "[2] 导入 + 落库"
python3 - <<'PY'
import zipfile
from xml.sax.saxutils import escape
NS='http://schemas.openxmlformats.org/spreadsheetml/2006/main'
def cell(ref,v): return '<c r="%s" t="inlineStr"><is><t>%s</t></is></c>'%(ref,escape(str(v)))
def sheet(rows):
    body=''.join('<row r="%d">%s</row>'%(i,''.join(cell(chr(65+j)+str(i),v) for j,v in enumerate(row))) for i,row in enumerate(rows,1))
    return '<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="%s"><sheetData>%s</sheetData></worksheet>'%(NS,body)
def write_book(path, sheets):
    """sheets: [(sheet_name, rows)]，行内列 <= 26。"""
    n=len(sheets)
    ct='<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'+''.join(
     '<Override PartName="/xl/worksheets/sheet%d.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'%i for i in range(1,n+1))+ \
     '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>'+ \
     '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/></Types>'
    rels='<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'+ \
     '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>'
    wb='<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="%s" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>'%NS+ \
     ''.join('<sheet name="%s" sheetId="%d" r:id="rId%d"/>'%(escape(nm),i+1,i+1) for i,(nm,_) in enumerate(sheets))+ '</sheets></workbook>'
    wbr='<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'+ \
     ''.join('<Relationship Id="rId%d" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet%d.xml"/>'%(i+1,i+1) for i in range(n))+ '</Relationships>'
    with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
        z.writestr('[Content_Types].xml',ct); z.writestr('_rels/.rels',rels)
        z.writestr('xl/workbook.xml',wb); z.writestr('xl/_rels/workbook.xml.rels',wbr)
        for i,(nm,rows) in enumerate(sheets):
            z.writestr('xl/worksheets/sheet%d.xml'%(i+1), sheet(rows))

# ① 原模板口径：运动项目表(7列) + 人数统计
s1=[['项目代码','项目名称','每组人数','每批组数','项目类型','场地号','每批所需时间(分)'],
    ['EX410','冒烟4x100接力','4','8','径赛','TRACK','30']]
s2=[['项目编码','每组需要人数','上报人数'], ['EX410','4','12']]
# ② 额外别名库 11 列：项目代码/项目名称/项目地点代码/项目地点/组人数/批次组数/批时间/场地容量/项目最大人数/项目实际人数/性别
s3=[['项目代码','项目名称','项目地点代码','项目地点','组人数','批次组数','批时间','场地容量','项目最大人数','项目实际人数','性别'],
    ['EXA1','冒烟别名项目','TRACK','田径场','4','5','25','6','40','12','男子组']]
write_book('import.xlsx', [('运动项目表', s1), ('人数统计', s2), ('运动项目表-别名', s3)])
print('  构造 import.xlsx 完成（运动项目表 + 人数统计 + 运动项目表别名11列）')

# ③ 固定列映射工作簿（Events.vue 9 列模板 + 固定 columnMap）
s4=[['项目代码','项目名称','每组人数','每批组数','项目类型','场地号','每批所需时间(分)','性别','最大报名人数'],
    ['EXF1','固定映射项目','4','8','径赛','TRACK','30','男子组','']]
write_book('fixed.xlsx', [('运动项目表', s4)])
print('  构造 fixed.xlsx 完成（运动项目表 9 列固定映射）')
PY

req_auth -X POST "http://127.0.0.1:$PORT/api/excel/import-multi" -F "files=@import.xlsx" -o import_result.json
python3 - <<'PY'
import json
d=json.load(open('import_result.json',encoding='utf-8'))
data=d.get('data') or {}
s=data.get('summary') or {}
print('  import summary:', json.dumps(s,ensure_ascii=False))
assert d.get('code') in (0,200,'0','200') or s, '导入响应无数据'
assert int(s.get('failed',0))==0, '导入存在失败行: %s'%json.dumps(data.get('sheets'),ensure_ascii=False)[:600]
assert int(s.get('imported',0))>=3, '导入成功行不足(应含 EX410 项目+人数统计+EXA1 别名项目): %s'%s
print('  PASS 导入无失败行（含别名 11 列自动识别）')
PY
[ $? -ne 0 ] && RC=1

# 固定列映射导入（Events.vue「导入运动项目表」口径：2 → maxPerHeat）
req_auth -X POST "http://127.0.0.1:$PORT/api/excel/import-with-mapping" \
  -F "file=@fixed.xlsx" -F "type=eventsimple" -F "hasHeader=true" \
  -F 'columnMap={"0":"eventCode","1":"eventName","2":"maxPerHeat","3":"concurrency","4":"category","5":"defaultVenueCode","6":"perBatchMinutes","7":"gender","8":"maxParticipants"}' \
  -o fixed_result.json
python3 - <<'PY'
import json
d=json.load(open('fixed_result.json',encoding='utf-8'))
data=d.get('data') or {}
print('  fixed-mapping:', json.dumps({k:data.get(k) for k in ('total','success','failed')},ensure_ascii=False))
assert d.get('code') in (0,200,'0','200') and data.get('success')==1, '固定映射导入失败: %s'%json.dumps(d,ensure_ascii=False)[:400]
print('  PASS 固定列映射导入成功')
PY
[ $? -ne 0 ] && RC=1

python3 - <<'PY'
import sqlite3
c=sqlite3.connect('sports_meet.db'); c.row_factory=sqlite3.Row

def get(code):
    row=c.execute("SELECT * FROM event WHERE code=?", (code,)).fetchone()
    assert row, '落库未找到 %s'%code
    return dict(row)

d=get('EX410')
print('  EX410:', {k:d.get(k) for k in ('team','team_members','max_per_heat','reported_headcount')})
assert d.get('team')==1, '接力应标记团体赛'
assert d.get('team_members')==4, 'team_members 应为 4'
assert d.get('max_per_heat')==4, 'max_per_heat 应为 4'
assert d.get('reported_headcount')==12, 'reported_headcount 应为 12'
print('  PASS EX410 团体标记/每组人数/上报人数落库正确')

a=get('EXA1')
print('  EXA1:', {k:a.get(k) for k in ('default_venue_code','default_venue','max_per_heat','team','team_members','concurrency','per_batch_minutes','lane_count','max_participants','reported_headcount','gender_limit','track')})
assert a.get('default_venue_code')=='TRACK', '项目地点代码应落 default_venue_code'
assert a.get('default_venue')=='田径场', '项目地点应落 default_venue'
assert a.get('max_per_heat')==4, '组人数应落 max_per_heat'
assert a.get('team')==1 and a.get('team_members')==4, '组人数 4>1 应标记团体且 team_members=4'
assert a.get('concurrency')==5, '批次组数应落 concurrency'
assert a.get('per_batch_minutes')==25, '批时间应落 per_batch_minutes'
assert a.get('lane_count')==6, '场地容量应落 lane_count（优先于批次组数）'
assert a.get('max_participants')==40, '项目最大人数应落 max_participants'
assert a.get('reported_headcount')==12, '项目实际人数应落 reported_headcount'
assert a.get('gender_limit')=='男子组', '性别应落 gender_limit'
print('  PASS EXA1 额外别名库 11 列全字段落库正确')

f=get('EXF1')
print('  EXF1:', {k:f.get(k) for k in ('max_per_heat','team','team_members','lane_count','gender_limit','track')})
assert f.get('max_per_heat')==4, '固定映射第2列每组人数必须落 max_per_heat（修复前会回退）'
assert f.get('team')==1 and f.get('team_members')==4, '固定映射每组人数应回退判团体'
assert f.get('lane_count')==8, '径赛道次=每批组数 8'
assert f.get('gender_limit')=='男子组', '性别应落 gender_limit'
print('  PASS EXF1 固定列映射（每组人数→maxPerHeat）落库正确')

open('event_id.txt','w').write(str(d['id']))
PY
[ $? -ne 0 ] && RC=1

# ---------- 3) 导出 ----------
echo "[3] 导出"
EID=$(cat event_id.txt 2>/dev/null || echo '0')
for spec in "arrangement?eventId=$EID:export_arr.xlsx" "order-book:export_ob.xlsx" "result-book:export_rb.xlsx"; do
  EP="${spec%%:*}"; F="${spec##*:}"
  CODE=$(req_auth -o "$F" -w "%{http_code}" "http://127.0.0.1:$PORT/api/excel/export/$EP")
  SZ=$(wc -c < "$F" 2>/dev/null || echo 0)
  V=$(python3 -c "import zipfile,sys; print(1 if zipfile.is_zipfile(sys.argv[1]) and 'xl/workbook.xml' in zipfile.ZipFile(sys.argv[1]).namelist() else 0)" "$F" 2>/dev/null)
  if [ "$CODE" = "200" ] && [ "$V" = "1" ] && [ "$SZ" -gt 1000 ]; then ok "导出 $EP ($SZ bytes, 有效 xlsx)"; else bad "导出 $EP (code=$CODE, size=$SZ, valid=$V)"; fi
done

# ---------- 4) 真实库复核 + 清理 ----------
MD5_AFTER=$(md5sum "$REAL_DB" | awk '{print $1}')
if [ "$MD5_BEFORE" = "$MD5_AFTER" ]; then ok "真实库未被改动 (md5 一致)"; else bad "真实库被改动！$MD5_BEFORE -> $MD5_AFTER"; fi
kill $PID 2>/dev/null
echo "== 结果: RC=$RC =="
exit $RC
