#!/usr/bin/env bash
# Excel 生成/导入端到端检查：隔离运行目录 + DB 副本，真实库零改动
set -u
ROOT="/c/Users/QBZ95/Desktop/tools/codes/sports"
ROOT_W="C:/Users/QBZ95/Desktop/tools/codes/sports"
JAR="$ROOT_W/sports-backend/target/sports-2.9.10.jar"
REAL_DB="$ROOT/sports-backend/sports_meet.db"
MD5_BEFORE=$(md5sum "$REAL_DB" | awk '{print $1}')
export JAVA_HOME="/c/Program Files/Java/jdk-21.0.10"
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
cur.execute("DELETE FROM registration WHERE event_id IN (SELECT id FROM event WHERE code IN ('EX410','EX412'))")
cur.execute("DELETE FROM event WHERE code IN ('EX410','EX412')")
c.commit(); c.close()
print('  seed: admin 密码固定, 清理 EX410/EX412')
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

TOKEN=""
for attempt in 1 2 3; do
  LOGIN=$(curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/auth/login" -H 'Content-Type: application/json' -d '{"username":"admin","password":"Smoke@2026"}')
  TOKEN=$(printf '%s' "$LOGIN" | python3 -c "import sys,json;print(json.load(sys.stdin).get('data',{}).get('accessToken',''))" 2>/dev/null)
  [ -n "$TOKEN" ] && break
  sleep 3
done
[ -z "$TOKEN" ] && { echo "FAIL: 登录失败"; kill $PID 2>/dev/null; exit 9; }
echo "  登录 OK, token len=${#TOKEN}"
AUTH="Authorization: Bearer $TOKEN"

# ---------- 1) 模板生成 ----------
echo "[1] 模板生成"
for spec in "headcount:tpl_headcount.xlsx" "multiworkbook:tpl_multi.xlsx" "eventsimple:tpl_eventsimple.xlsx"; do
  TYPE="${spec%%:*}"; FILE="${spec##*:}"
  CODE=$(curl -s --noproxy '*' -H "$AUTH" -o "$FILE" -w "%{http_code}" "http://127.0.0.1:$PORT/api/excel/template/$TYPE")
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

# ---------- 2) 构造导入工作簿（真实自动映射口径） ----------
echo "[2] 导入 + 落库"
python3 - <<'PY'
import zipfile
from xml.sax.saxutils import escape
NS='http://schemas.openxmlformats.org/spreadsheetml/2006/main'
def cell(ref,v): return '<c r="%s" t="inlineStr"><is><t>%s</t></is></c>'%(ref,escape(str(v)))
def sheet(rows):
    body=''.join('<row r="%d">%s</row>'%(i,''.join(cell(chr(65+j)+str(i),v) for j,v in enumerate(row))) for i,row in enumerate(rows,1))
    return '<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="%s"><sheetData>%s</sheetData></worksheet>'%(NS,body)
s1=[['项目代码','项目名称','每组人数','每批组数','项目类型','场地号','每批所需时间(分)'],
    ['EX410','冒烟4x100接力','4','8','径赛','TRACK','30']]
s2=[['项目编码','每组需要人数','上报人数'], ['EX410','4','12']]
ct='<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'+''.join(
 '<Override PartName="/xl/worksheets/sheet%d.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'%i for i in (1,2))+ \
 '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>'+ \
 '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/></Types>'
rels='<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'+ \
 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>'
wb='<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="%s" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>'%NS+ \
 '<sheet name="运动项目表" sheetId="1" r:id="rId1"/><sheet name="人数统计" sheetId="2" r:id="rId2"/></sheets></workbook>'
wbr='<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'+ \
 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>'+ \
 '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/></Relationships>'
with zipfile.ZipFile('import.xlsx','w',zipfile.ZIP_DEFLATED) as z:
    z.writestr('[Content_Types].xml',ct); z.writestr('_rels/.rels',rels)
    z.writestr('xl/workbook.xml',wb); z.writestr('xl/_rels/workbook.xml.rels',wbr)
    z.writestr('xl/worksheets/sheet1.xml',sheet(s1)); z.writestr('xl/worksheets/sheet2.xml',sheet(s2))
print('  构造 import.xlsx 完成（运动项目表 + 人数统计）')
PY

curl -s --noproxy '*' -X POST "http://127.0.0.1:$PORT/api/excel/import-multi" -H "$AUTH" -F "files=@import.xlsx" -o import_result.json
python3 - <<'PY'
import json
d=json.load(open('import_result.json',encoding='utf-8'))
data=d.get('data') or {}
s=data.get('summary') or {}
print('  import summary:', json.dumps(s,ensure_ascii=False))
assert d.get('code') in (0,200,'0','200') or s, '导入响应无数据'
assert int(s.get('failed',0))==0, '导入存在失败行'
assert int(s.get('imported',0))>=2, '导入成功行不足'
print('  PASS 导入无失败行')
PY
[ $? -ne 0 ] && RC=1

python3 - <<'PY'
import sqlite3, json
c=sqlite3.connect('sports_meet.db'); c.row_factory=sqlite3.Row
row=c.execute("SELECT * FROM event WHERE code='EX410'").fetchone()
if not row:
    print('  FAIL 落库未找到 EX410'); raise SystemExit(1)
d=dict(row)
print('  EX410:', {k:d.get(k) for k in ('team','team_members','max_per_heat','reported_headcount')})
assert d.get('team')==1, '接力应标记团体赛'
assert d.get('team_members')==4, 'team_members 应为 4'
assert d.get('max_per_heat')==4, 'max_per_heat 应为 4'
assert d.get('reported_headcount')==12, 'reported_headcount 应为 12'
print('  PASS 团体标记/每组人数/上报人数落库正确')
open('event_id.txt','w').write(str(d['id']))
PY
[ $? -ne 0 ] && RC=1

# ---------- 3) 导出 ----------
echo "[3] 导出"
EID=$(cat event_id.txt 2>/dev/null || echo '0')
for spec in "arrangement?eventId=$EID:export_arr.xlsx" "order-book:export_ob.xlsx" "result-book:export_rb.xlsx"; do
  EP="${spec%%:*}"; F="${spec##*:}"
  CODE=$(curl -s --noproxy '*' -H "$AUTH" -o "$F" -w "%{http_code}" "http://127.0.0.1:$PORT/api/excel/export/$EP")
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
